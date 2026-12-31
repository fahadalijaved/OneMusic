#!/usr/bin/env bash
# No-trace gate. Fails when a tracked file, a tracked file name or a built APK contains a word from either list.
#
#   TRACE_WORDS    newline-separated extended regexes. Allowed only in LICENSE, NOTICE, README.md and
#                  app/src/main/assets/legal/, and in Copyright / SPDX / Licensed lines within the first 30 lines of a file.
#   PRIVATE_WORDS  newline-separated extended regexes. Allowed nowhere.
#
# Both lists are matched case-insensitively. They live outside the repo (CI secrets, an untracked local copy);
# this script holds no pattern of its own. Either list empty: the gate fails.
#
#   tools/trace-gate.sh              scan the tracked tree: the content and the names of `git ls-files`
#   tools/trace-gate.sh --apk FILE   scan every APK entry (names and content) except assets/legal/, and check that
#                                    lib/*/libonemusic_*.so export nothing but JNI_OnLoad
#   tools/trace-gate.sh --log RANGE  scan the commits in RANGE (a git revision range, e.g. A..B, or one commit for its whole
#                                    history): author and committer names and e-mails, and the whole message. Neither list
#                                    is allowed anywhere here. With COMMIT_AUTHOR set, every author name must equal it.
#
# The APK holds every library's identifiers, and a listed word can occur inside an unrelated one (the way "pal"
# occurs in "principal"). In APK content a match therefore does not count when it starts with a lower-case letter
# right after another letter; a match at a word start or a camel-case hump always counts. Entries with NUL bytes
# (binary XML, resources.arsc: UTF-16 strings) are also read with the NULs taken out. A dex file keeps every name
# and text in its string table; its instructions are numbers that spell a short word by chance now and then, so
# matches that lie wholly in them are noted and not counted (a dex file whose layout can't be read is scanned whole).
# The APK content scan runs in Perl, so patterns must keep to what extended regexes and Perl read alike.
#
# With CI set, findings are reported by list and pattern number only, so the log never shows a listed word.
# Run the gate locally to see the matching lines.
#
# Exit status: 0 clean, 1 findings, 2 usage or setup error.

set -euo pipefail

die() {
    echo "trace-gate: $*" >&2
    exit 2
}

usage="usage: tools/trace-gate.sh [--apk FILE | --log RANGE]"
mode=source
apk=
range=
case "${1:-}" in
    "") ;;
    --apk)
        [ $# -eq 2 ] || die "$usage"
        mode=apk
        apk=$2
        [ -f "$apk" ] || die "no such APK: $apk"
        ;;
    --log)
        [ $# -eq 2 ] || die "$usage"
        mode=log
        range=$2
        ;;
    -h | --help)
        sed -n '2,24p' "$0"
        exit 0
        ;;
    *) die "$usage" ;;
esac

[ -n "${TRACE_WORDS:-}" ] || die "TRACE_WORDS is empty"
[ -n "${PRIVATE_WORDS:-}" ] || die "PRIVATE_WORDS is empty"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

# One pattern per line; carriage returns and blank lines dropped.
load_list() {
    printf '%s\n' "$1" | tr -d '\r' | sed -e '/^[[:space:]]*$/d'
}
load_list "$TRACE_WORDS" >"$tmp/trace"
load_list "$PRIVATE_WORDS" >"$tmp/private"
[ -s "$tmp/trace" ] || die "TRACE_WORDS holds no pattern"
[ -s "$tmp/private" ] || die "PRIVATE_WORDS holds no pattern"

quiet=${CI:-}
found=0

# Runs a search command. Exit status 1 means "no match"; anything above that (a bad pattern, an unreadable file)
# stops the gate instead of passing silently.
search() {
    local rc=0
    "$@" || rc=$?
    [ "$rc" -le 1 ] || die "search failed with status $rc (a bad pattern?)"
}

# report LIST NUMBER WHAT FILE: one finding, its details (one per line) in FILE.
report() {
    local list=$1 n=$2 what=$3 details=$4
    found=1
    if [ -n "$quiet" ]; then
        echo "::error::trace-gate: $list word #$n: $(wc -l <"$details") $what"
    else
        echo "trace-gate: $list word #$n /$(sed -n "${n}p" "$tmp/$list")/: $what"
        cut -c1-240 "$details" | sed 's/^/    /'
    fi
}

scan_source() {
    cd "$(git rev-parse --show-toplevel)"
    git ls-files >"$tmp/files"

    local list n pat
    for list in trace private; do
        n=0
        while IFS= read -r pat; do
            n=$((n + 1))

            # File names. Trace words may name files under the legal assets only.
            search grep -i -E -e "$pat" "$tmp/files" >"$tmp/names"
            if [ "$list" = trace ]; then
                search grep -v -E '^app/src/main/assets/legal/' "$tmp/names" >"$tmp/hits"
            else
                mv "$tmp/names" "$tmp/hits"
            fi
            if [ -s "$tmp/hits" ]; then report "$list" "$n" "file name(s)" "$tmp/hits"; fi

            # Content, binary files included.
            if [ "$list" = trace ]; then
                search git grep -n -a -i -E -e "$pat" -- . \
                    ':(exclude)LICENSE' ':(exclude)NOTICE' ':(exclude)README.md' \
                    ':(exclude)app/src/main/assets/legal' >"$tmp/raw"
                # Licence notices near the top of a file may name the original author.
                awk '{
                    text = $0
                    if (match(text, /^[^:]*:[0-9]+:/)) {
                        k = split(substr(text, 1, RLENGTH - 1), head, ":")
                        line = head[k] + 0
                        body = substr(text, RLENGTH + 1)
                        if (line <= 30 && body ~ /Copyright|SPDX|Licensed/) next
                    }
                    print
                }' "$tmp/raw" >"$tmp/hits"
            else
                search git grep -n -a -i -E -e "$pat" -- . >"$tmp/hits"
            fi
            if [ -s "$tmp/hits" ]; then report "$list" "$n" "line(s)" "$tmp/hits"; fi
        done <"$tmp/$list"
    done

    [ "$found" -eq 0 ] || exit 1
    echo "trace-gate: source clean ($(wc -l <"$tmp/files") tracked files)"
}

# Commit metadata and messages: both lists, no exceptions (a licence file's exemption has no meaning for a commit message).
scan_log() {
    cd "$(git rev-parse --show-toplevel)"
    git rev-parse --verify --quiet "${range##*..}^{commit}" >/dev/null || die "no such commit: ${range##*..}"
    # One block per commit: "commit <sha>", then the identities and the message, each line prefixed with the commit.
    git log --format='%H%x09%an%x09%ae%x09%cn%x09%ce%n%B%n%x00' "$range" -- >"$tmp/log" || die "git log failed for $range"
    awk 'BEGIN { RS = "\0\n?" } NF {
        n = split($0, lines, "\n"); split(lines[1], head, "\t"); sha = substr(head[1], 1, 10)
        print sha ": " head[2] " <" head[3] "> / " head[4] " <" head[5] ">"
        for (i = 2; i <= n; i++) if (lines[i] != "") print sha ": " lines[i]
    }' "$tmp/log" >"$tmp/lines"
    local commits
    commits=$(git rev-list --count "$range" --)

    local list n pat
    for list in trace private; do
        n=0
        while IFS= read -r pat; do
            n=$((n + 1))
            search grep -i -E -e "$pat" "$tmp/lines" >"$tmp/hits"
            if [ -s "$tmp/hits" ]; then report "$list" "$n" "commit line(s)" "$tmp/hits"; fi
        done <"$tmp/$list"
    done

    if [ -n "${COMMIT_AUTHOR:-}" ]; then
        git log --format='%h %an' "$range" -- | awk -v want="$COMMIT_AUTHOR" '{ sha = $1; $1 = ""; sub(/^ /, ""); if ($0 != want) print sha }' >"$tmp/authors"
        if [ -s "$tmp/authors" ]; then
            found=1
            echo "${quiet:+::error::}trace-gate: $(wc -l <"$tmp/authors") commit(s) not authored by the expected name: $(tr '\n' ' ' <"$tmp/authors")"
        fi
    fi

    [ "$found" -eq 0 ] || exit 1
    echo "trace-gate: commits clean ($commits in $range)"
}

# Prints "<pattern number> TAB <entry> TAB <snippet>" for every counted match of the patterns in $1 within the
# files under $2 (at most three snippets per pattern and entry). See the header for what counts.
write_apk_scanner() {
    cat >"$tmp/scan.pl" <<'PERL'
use strict;
use warnings;
use File::Find;

my ($pattern_file, $dir) = @ARGV;
open(my $pf, '<', $pattern_file) or die "trace-gate: cannot read the pattern list\n";
my @patterns;
while (my $p = <$pf>) {
    chomp $p;
    my $re = eval { qr/$p/i };
    die "trace-gate: pattern #" . (@patterns + 1) . " is not a valid regex\n" unless defined $re;
    push @patterns, $re;
}
close $pf;

my @files;
find({ wanted => sub { push @files, $File::Find::name if -f $_ }, no_chdir => 1 }, $dir);

# Where a dex file's instructions lie (its map's section 0x2001, up to the next section); nothing if that can't be told.
sub instructions {
    my ($dex) = @_;
    return if length($dex) < 0x70 || substr($dex, 0, 4) ne "dex\n";
    my $map = unpack('V', substr($dex, 0x34, 4));
    return if $map < 0x70 || $map + 4 > length($dex);
    my $n = unpack('V', substr($dex, $map, 4));
    return if $n < 1 || $n > 64 || $map + 4 + 12 * $n > length($dex);
    my @sections = sort { $a->[1] <=> $b->[1] }
        map { [unpack('v x2 x4 V', substr($dex, $map + 4 + 12 * $_, 12))] } 0 .. $n - 1;
    for my $i (0 .. $#sections - 1) {
        next if $sections[$i][0] != 0x2001;
        my ($from, $to) = ($sections[$i][1], $sections[$i + 1][1]);
        return ($from, $to) if $from >= 0x70 && $to <= length($dex);
    }
    return;
}

for my $file (sort @files) {
    open(my $fh, '<:raw', $file) or die "trace-gate: cannot read $file\n";
    my $raw = do { local $/; <$fh> };
    close $fh;
    (my $entry = $file) =~ s{^\Q$dir\E/}{};
    my ($code, $code_end) = $entry =~ /\.dex$/ ? instructions($raw) : ();
    my @texts = ($raw);
    push @texts, ($raw =~ tr/\0//dr) if $entry !~ /\.(dex|so)$/ && index($raw, "\0") >= 0;
    for my $n (1 .. @patterns) {
        my $re = $patterns[$n - 1];
        my $count = 0;
        my $chance = 0;
        for my $text (@texts) {
            while ($text =~ /$re/g) {
                my ($start, $end) = ($-[0], $+[0]);
                pos($text) = $start + 1 if $end == $start;
                my $prev = $start > 0 ? substr($text, $start - 1, 1) : '';
                next if $prev =~ /[A-Za-z]/ && substr($text, $start, 1) =~ /[a-z]/;
                if (defined $code && $start >= $code && $end <= $code_end) {
                    $chance++;
                    next;
                }
                $count++;
                next if $count > 3;
                my $from = $start > 30 ? $start - 30 : 0;
                (my $snippet = substr($text, $from, $end - $from + 30)) =~ s/[^\x20-\x7e]/./g;
                print "$n\t$entry\t$snippet\n";
            }
        }
        print "$n\t$entry\t(" . ($count - 3) . " more)\n" if $count > 3;
        print STDERR "trace-gate: note: pattern #$n: $chance chance match(es) among the instructions of $entry, not counted\n" if $chance;
    }
}
PERL
}

scan_apk() {
    local dir="$tmp/apk"
    mkdir "$dir"
    unzip -Z1 "$apk" >"$tmp/all-entries"
    search grep -v -E '^assets/legal/' "$tmp/all-entries" >"$tmp/entries"
    if grep -q -E '^assets/legal/' "$tmp/all-entries"; then
        search unzip -q -o "$apk" -d "$dir" -x 'assets/legal/*'
    else
        search unzip -q -o "$apk" -d "$dir"
    fi
    write_apk_scanner

    local list n pat
    for list in trace private; do
        n=0
        while IFS= read -r pat; do
            n=$((n + 1))

            search grep -i -E -e "$pat" "$tmp/entries" >"$tmp/hits"
            if [ -s "$tmp/hits" ]; then report "$list" "$n" "entry name(s)" "$tmp/hits"; fi
        done <"$tmp/$list"

        perl "$tmp/scan.pl" "$tmp/$list" "$dir" >"$tmp/content-$list" || die "the APK content scan failed"
        n=0
        while IFS= read -r pat; do
            n=$((n + 1))
            if [ -n "$quiet" ]; then
                awk -F '\t' -v n="$n" '$1 == n { print $2 }' "$tmp/content-$list" | sort -u >"$tmp/hits"
                what="entry/entries with content matches"
            else
                awk -F '\t' -v n="$n" '$1 == n { print $2 ": " $3 }' "$tmp/content-$list" >"$tmp/hits"
                what="content match(es)"
            fi
            if [ -s "$tmp/hits" ]; then report "$list" "$n" "$what" "$tmp/hits"; fi
        done <"$tmp/$list"
    done

    # OneMusic's own native libraries export JNI_OnLoad and nothing else (no Java_* names, no internals).
    local so libs=0
    : >"$tmp/exports"
    for so in "$dir"/lib/*/libonemusic_*.so; do
        [ -e "$so" ] || continue
        libs=$((libs + 1))
        nm -D --defined-only "$so" >"$tmp/symbols"
        awk -v p="${so#"$dir"/}: " 'NF { sym = $NF; sub(/@.*/, "", sym); if (sym != "JNI_OnLoad") print p sym }' \
            "$tmp/symbols" >>"$tmp/exports"
    done
    if [ -s "$tmp/exports" ]; then
        found=1
        if [ -n "$quiet" ]; then
            echo "::error::trace-gate: $(wc -l <"$tmp/exports") export(s) besides JNI_OnLoad in libonemusic_*.so"
        else
            echo "trace-gate: exports besides JNI_OnLoad:"
            sed 's/^/    /' "$tmp/exports"
        fi
    fi

    [ "$found" -eq 0 ] || exit 1
    echo "trace-gate: APK clean ($(wc -l <"$tmp/entries") entries scanned, $libs own native libraries)"
}

case "$mode" in
    source) scan_source ;;
    apk) scan_apk ;;
    log) scan_log ;;
esac
