// The page behind an invitation's link, https://your-server/join/CODE. OneMusic reads the link itself, from a QR code; this is for whoever
// opens it in a browser or with the camera: the code, and a button that hands the link to the app. The page is the same for every code,
// and does not say whether there is a session with it: what it shows of the code it takes from its own address.
import { createHash } from 'node:crypto'

const script = `
const code = location.pathname.replace(/\\/+$/, '').split('/').pop().toUpperCase()
document.getElementById('code').textContent = code.slice(0, 3) + ' ' + code.slice(3)
const missing = location.origin + location.pathname + '#missing'
document.getElementById('open').href = 'intent://' + location.host + location.pathname +
  '#Intent;scheme=onemusic;package=com.fahadali.onemusic;S.browser_fallback_url=' + encodeURIComponent(missing) + ';end'
`

const style = `
:root { color-scheme: light dark; --page: #f2f2f4; --card: #fcfcfe; --text: #000; --soft: #6e6e73; --blue: #387aff }
@media (prefers-color-scheme: dark) { :root { --page: #000; --card: #17171a; --text: #fafafa; --soft: #a3a3a8 } }
* { box-sizing: border-box; margin: 0 }
body { min-height: 100vh; min-height: 100dvh; display: grid; place-items: center; padding: 24px; background: var(--page); color: var(--text);
  font: 16px/1.45 "SamsungOne", "One UI Sans", Roboto, system-ui, sans-serif; text-align: center }
main { width: 100%; max-width: 400px; padding: 32px 24px; border-radius: 28px; background: var(--card) }
h1 { font-size: 22px; line-height: 1.3 }
p { color: var(--soft) }
#code { margin: 20px 0 24px; color: var(--text); font-size: 36px; font-weight: 600; letter-spacing: .12em }
a { display: block; margin-bottom: 20px; padding: 14px 24px; border-radius: 26px; background: var(--blue); color: #fff; font-weight: 600; text-decoration: none }
a:active { opacity: .7 }
#missing { display: none; margin-bottom: 20px; color: var(--text) }
#missing:target { display: block }
`

export const page = `<!doctype html>
<html lang="en">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>Listen together in OneMusic</title>
<style>${style}</style>
<main>
<h1>Listen together in OneMusic</h1>
<p id="code"></p>
<a id="open" href="#missing">Open OneMusic</a>
<p id="missing" role="status">OneMusic isn’t on this phone, or is too old for this link. Ask your friend for the newest version, then open the link again.</p>
<p>Or in OneMusic, open Listen together, tap Join with a code, and enter the code or paste this page’s link.</p>
</main>
<script>${script}</script>
</html>
`

const allowed = (what) => `'sha256-${createHash('sha256').update(what).digest('base64')}'`

export const headers = {
  'content-type': 'text/html; charset=utf-8',
  'cache-control': 'no-store',
  'content-security-policy': `default-src 'none'; style-src ${allowed(style)}; script-src ${allowed(script)}; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`,
  'referrer-policy': 'no-referrer',
  'x-content-type-options': 'nosniff',
}

/** Whether [url], as a request names it, is an invitation's. */
export const isInvite = (url) => /^\/join\/[A-Za-z0-9]{4,12}\/?(\?.*)?$/.test(url)

/** What tells Android that the invitations of this address are the app's to open: [certificate], the SHA-256 of the one it is signed with. */
export const appLinks = (certificate) => [{
  relation: ['delegate_permission/common.handle_all_urls'],
  target: { namespace: 'android_app', package_name: 'com.fahadali.onemusic', sha256_cert_fingerprints: [certificate] },
}]
