// Run with node --test tools/spotify-page.test.mjs. No network or real account required.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';

const script = readFileSync(new URL('../app/src/main/assets/spotify_page.js', import.meta.url), 'utf8');
const origin = 'https://open.spotify.com';
const key = 'AbCdEFghiJKlmno0123456';

function read(pathname, document, first = true, host = origin, library = false) {
    const location = { origin: host, pathname };
    const getComputedStyle = () => ({ overflowY: 'auto' });
    return structuredClone(runInNewContext(script + '(' + first + ',' + library + ')', { location, document, getComputedStyle }));
}

test('ignores sign-in, unrelated sites and unrelated pages before inspecting any content', () => {
    assert.equal(read('/collection/tracks', null, true, 'https://accounts.spotify.com'), null);
    assert.equal(read('/collection/tracks', null, true, 'https://open.spotify.com.example.org'), null);
    assert.equal(read('/artist/' + key, null), null);
});

test('only returns playlist IDs and names from a library, without tracking fields', () => {
    const item = {
        innerText: 'Test list\nPlaylist', pathname: '/playlist/' + key,
        closest: () => null, getClientRects: () => [1],
    };
    const main = { querySelectorAll: () => [item, { ...item, pathname: '/album/' + key }] };
    const doc = { querySelector: () => main };
    assert.deepEqual(read('/collection/playlists', doc).rows, [[key, 'Test list']]);
});

function trackPage(scroll) {
    const row = {
        getClientRects: () => [1], closest: () => null, parentElement: scroll,
        querySelector: () => ({ innerText: 'Example track' }),
        querySelectorAll: () => ['Artist A', 'Artist B', 'Artist A'].map(innerText => ({ innerText })),
    };
    const main = {
        querySelector: () => ({ innerText: 'Test playlist' }),
        querySelectorAll: selector => selector.startsWith('a') ? [{ closest: () => row }] : [row],
    };
    return { querySelector: () => main };
}

test('reads Liked Songs and localized private playlist paths, with unique credits', () => {
    const page = trackPage(null);
    assert.deepEqual(read('/collection/tracks', page), {
        id: 'liked', title: 'Test playlist', rows: [['Example track', 'Artist A, Artist B']], end: true,
    });
    assert.equal(read('/intl-en/playlist/' + key, page).id, key);
});

test('returns to the top before collecting a virtual list and advances with overlap', () => {
    const scroll = { scrollTop: 100, clientHeight: 100, scrollHeight: 600 };
    const page = trackPage(scroll);
    assert.deepEqual(read('/collection/tracks', page).rows, []);
    assert.equal(scroll.scrollTop, 0);
    assert.equal(read('/collection/tracks', page, false).end, false);
    assert.equal(scroll.scrollTop, 80);
    scroll.scrollTop = 500;
    assert.equal(read('/collection/tracks', page, false).end, true);
});

test('a desktop redirect to Home only syncs the library sidebar, never recommendations', () => {
    const saved = {
        innerText: '', pathname: '/playlist/' + key,
        closest: () => ({ innerText: 'Saved list\nPlaylist' }), getClientRects: () => [1],
    };
    const sidebar = { querySelectorAll: () => [saved] };
    const main = { querySelectorAll: () => { throw Error('Read recommendations'); } };
    const doc = { querySelector: s => s.startsWith('main') ? main : sidebar };
    assert.equal(read('/', doc), null);
    assert.deepEqual(read('/intl-en/', doc, true, origin, true).rows, [[key, 'Saved list']]);
    assert.deepEqual(read('/', { querySelector: () => null }, true, origin, true).rows, []);
});

test('collects every visible library item before scrolling the list, including URI rows', () => {
    const scroll = { scrollTop: 0, clientHeight: 300, scrollHeight: 1300 };
    const item = {
        innerText: 'Example', parentElement: scroll,
        closest: () => null, getClientRects: () => [1],
    };
    const main = { querySelectorAll: () => [
        { ...item, pathname: '/playlist/' + key },
        { ...item, getAttribute: () => 'spotify:playlist:' + key.toUpperCase() },
    ] };
    const doc = { querySelector: () => main };
    assert.deepEqual(read('/collection', doc).rows, [[key, 'Example'], [key.toUpperCase(), 'Example']]);
    assert.equal(scroll.scrollTop, 240);
});

test('continues past an initial library screen of albums without importing them', () => {
    const scroll = { scrollTop: 0, clientHeight: 400, scrollHeight: 1600 };
    const main = { querySelectorAll: () => [], querySelector: () => ({ parentElement: scroll }) };
    const doc = { querySelector: () => main };
    const batch = read('/collection/playlists', doc, true, origin, true);
    assert.deepEqual(batch.rows, []);
    assert.equal(batch.end, false);
    assert.equal(scroll.scrollTop, 320);
});

test('a visible login button prevents importing recommendations as a library', () => {
    const doc = { querySelector: selector => selector.includes('login-button') ? { getClientRects: () => [1] } : null };
    assert.equal(read('/', doc, true, origin, true).signedOut, true);
    assert.equal(read('/collection/tracks', doc).signedOut, true);
});

test('a library with only Liked Songs still starts the import', () => {
    const main = { querySelectorAll: () => [] };
    const doc = { querySelector: s => s.includes('collection/tracks') ? { getClientRects: () => [1] } : main };
    assert.equal(read('/collection/playlists', doc).liked, true);
});

test('a hidden or unmeasured browser cannot report a stale end of list during handoff', () => {
    for (const document of [{hidden: true}, {documentElement: {clientHeight: 0}}]) {
        assert.deepEqual(read('/collection/playlists', document, false), {id: 'library', waiting: true});
        assert.deepEqual(read('/collection/tracks', document, false), {id: 'liked', waiting: true});
    }
});
