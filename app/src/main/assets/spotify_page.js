// Read only the links and labels rendered on the Spotify page the listener selected.
// No bridge, storage, credentials, internal web-player state or network calls.
(function (first, requestedLibrary) {
    if (location.origin !== 'https://open.spotify.com') return null;
    const path = location.pathname.replace(/^\/intl-[a-z-]+/i, '').replace(/\/$/, '');
    const playlist = path.match(/^\/playlist\/([a-zA-Z0-9]{22})$/);
    // Desktop Spotify sometimes redirects Library to Home, with saved playlists in the sidebar.
    // Never treat the recommendations in the main Home feed as saved playlists.
    const sidebarOnly = requestedLibrary && path === '';
    const library = sidebarOnly || /^\/collection(?:\/playlists)?$/.test(path);
    const id = library ? 'library' : path === '/collection/tracks' ? 'liked' : playlist?.[1];
    if (!id) return null;
    // During a window transfer Chromium can briefly expose the old rendered rows.
    if (document.hidden || document.documentElement?.clientHeight === 0) return {id, waiting: true};

    if (library || id === 'liked') {
        const login = document.querySelector('[data-testid="login-button"], [data-testid="login-button-desktop"]');
        if (login?.getClientRects?.().length) return {id, signedOut: true, rows: [], end: true};
    }
    const main = document.querySelector('main, [role="main"]') || document.body;
    const text = node => (node?.innerText || node?.textContent || '').trim().split('\n')[0].slice(0, 200);
    const title = library ? '' : text(main.querySelector('h1')) || document.title.split(' | ')[0].slice(0, 200);
    const rows = [];
    let firstRow;
    if (library) {
        const sidebar = document.querySelector('[data-testid="YourLibraryX"], [data-testid="your-library"], [data-testid="library-container"], #Desktop_LeftSidebar_Id')
            || document.querySelector('nav[aria-label]');
        const roots = sidebarOnly ? [sidebar] : [main, sidebar];
        for (const root of roots) {
            if (!root) continue;
            for (const a of root.querySelectorAll('a[href*="/playlist/"], [data-uri^="spotify:playlist:"]')) {
                const key = a.pathname?.match(/\/playlist\/([a-zA-Z0-9]{22})\/?$/)?.[1]
                    || a.getAttribute?.('data-uri')?.match(/^spotify:playlist:([a-zA-Z0-9]{22})$/)?.[1];
                const card = a.closest('[data-testid="playlist-card"], [data-encore-id="listRow"], [role="listitem"], li');
                const name = text(a) || text(card) || a.getAttribute('aria-label');
                if (!key || !name || !a.getClientRects().length) continue;
                rows.push([key, name.slice(0, 200)]);
                firstRow ||= a;
            }
            // A mixed library can start with albums and artists. Scroll past those, without importing them.
            if (!firstRow) firstRow = root.querySelector?.('[data-encore-id="listRow"], [role="listitem"], li');
            if (firstRow) break;
        }
    } else {
        const items = new Set(main.querySelectorAll('[data-testid="tracklist-row"], [role="row"][aria-rowindex]'));
        for (const a of main.querySelectorAll('a[href*="/track/"]')) {
            const row = a.closest('[data-testid="tracklist-row"], [role="row"], li, [role="listitem"]');
            if (row) items.add(row);
        }
        for (const row of items) {
            if (!row.getClientRects().length || row.closest('[data-testid="recommendations"]')) continue;
            const track = row.querySelector('a[href*="/track/"]');
            const name = text(track) || text(row.querySelector('[data-testid="internal-track-link"], [data-testid="track-name"]'));
            const artists = [...row.querySelectorAll('a[href*="/artist/"]')].map(text).filter(Boolean);
            const artist = [...new Set(artists)].join(', ') || text(row.querySelector('[data-testid="track-artist"]'));
            if (!name || !artist) continue;
            rows.push([name, artist.slice(0, 200)]);
            firstRow ||= row;
        }
    }
    if (!firstRow) {
        const liked = library && document.querySelector('a[href*="/collection/tracks"]');
        if (liked?.getClientRects?.().length) return {id, title, rows, end: true, liked: true};
        return {id, title, rows, end: true};
    }
    let scroller = firstRow.parentElement;
    while (scroller && scroller !== document.body &&
        (scroller.scrollHeight <= scroller.clientHeight + 1 ||
        !/auto|scroll/.test(getComputedStyle(scroller).overflowY))) scroller = scroller.parentElement;
    if (!scroller || scroller === document.body) scroller = document.scrollingElement;
    if (!scroller) return {id, title, rows, end: true};
    if (first && scroller.scrollTop > 1) {
        scroller.scrollTop = 0;
        return {id, title, rows: [], end: false};
    }
    const end = scroller.scrollTop + scroller.clientHeight >= scroller.scrollHeight - 2;
    if (!end) scroller.scrollTop += Math.max(1, Math.floor(scroller.clientHeight * 0.8));
    return {id, title, rows, end};
})
