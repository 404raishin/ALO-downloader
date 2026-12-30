// Runs app/src/main/assets/page/profile-list.js on made-up data: node --test tools/tests/*.mjs
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = readFileSync(new URL('../../app/src/main/assets/page/profile-list.js', import.meta.url), 'utf8');

function page({path = '/alo.test/', scripts = [], links = [], answers = {}} = {}) {
  const asked = [];
  const tags = scripts.map((s) => ({textContent: typeof s === 'string' ? s : JSON.stringify(s)}));
  const window = {
    innerHeight: 800,
    scrollBy() {},
    fetch(url) {
      asked.push(String(url));
      const [status, body] = answers[url] ?? [200, '{}'];
      return Promise.resolve({status, clone: () => ({text: () => Promise.resolve(body)})});
    },
  };
  window.top = window;
  const document = {
    cookie: '', documentElement: {scrollTop: 0, scrollHeight: 5000}, scrollingElement: null,
    querySelectorAll: (q) => (q.startsWith('script') ? tags : links),
  };
  const context = {window, document, location: {href: 'https://www.instagram.com' + path, pathname: path}};
  vm.runInNewContext(source, context);
  return {
    window, asked, tags,
    take: (ask = {}) => JSON.parse(window.__aloList.take({max: 50, user: 'alo.test', kind: 'PROFILE', ...ask})),
  };
}

const pic = (n, w = 1080) => ({image_versions2: {candidates: [{url: `https://cdn/${n}-s.jpg`, width: 320, height: 320}, {url: `https://cdn/${n}.jpg`, width: w, height: w}]}});
const clip = (n) => ({...pic(n + 'c'), media_type: 2, video_versions: [{url: `https://cdn/${n}.mp4`, width: 720, height: 1280}]});
const me = {username: 'alo.test', pk: '77'};
const timeline = (nodes, more = false) => ({data: {xdt_api__v1__feed__user_timeline_graphql_connection: {edges: nodes.map((node) => ({node})), page_info: {has_next_page: more}}}});
const settle = () => new Promise((r) => setTimeout(r, 5));

test('reads the grid in the page, best files, in order', () => {
  const p = page({scripts: [timeline([
    {code: 'AAAAA1', user: me, media_type: 1, ...pic('a')},
    {code: 'AAAAA2', user: me, media_type: 8, carousel_media: [{pk: 1, media_type: 1, ...pic('b')}, {pk: 2, ...clip('v')}]},
  ], true)]});
  const got = p.take();
  assert.deepEqual(got.posts.map((x) => x.k), ['AAAAA1', 'AAAAA2']);
  assert.deepEqual(got.posts[1].files.map((f) => [f.u, f.vid]), [['https://cdn/b.jpg', false], ['https://cdn/v.mp4', true]]);
  assert.equal(got.posts[0].files[0].t, 'https://cdn/a-s.jpg');
  assert.equal(got.next, true);
  assert.equal(p.take().posts.length, 0);
});

test('hands over in parts and leaves out known posts', () => {
  const p = page({scripts: [timeline([1, 2, 3, 4].map((n) => ({code: 'POST0' + n, user: me, ...pic(n)})))]});
  const first = p.take({max: 2, skip: ['POST01']});
  assert.deepEqual([first.posts.map((x) => x.k), first.left], [['POST02', 'POST03'], 1]);
  assert.deepEqual(p.take({max: 2, skip: ['POST01']}).posts.map((x) => x.k), ['POST04']);
});

test('reads what the page fetches, also line by line', async () => {
  const url = 'https://www.instagram.com/graphql/query';
  const body = 'for (;;);' + JSON.stringify(timeline([{code: 'FETCH1', user: me, ...pic('f')}])) + '\n' + JSON.stringify({extensions: {}});
  const p = page({answers: {[url]: [200, body]}});
  await p.window.fetch(url);
  await settle();
  assert.deepEqual(p.take().posts.map((x) => x.k), ['FETCH1']);
});

test('leaves out other people, suggestions and tagged posts', () => {
  const p = page({scripts: [
    timeline([{code: 'OTHER1', user: {username: 'someone'}, ...pic('o')}, {code: 'COAUT1', user: {username: 'someone'}, coauthor_producers: [me], ...pic('c')}]),
    {xdt_api__v1__usertags__user_id__feed_connection: {edges: [{node: {code: 'TAGGD1', user: {username: 'fan'}, ...pic('t')}}], page_info: {has_next_page: false}}},
    {suggested_posts: [{code: 'SUGGE1', user: me, ...pic('s')}]},
  ]});
  assert.deepEqual(p.take().posts.map((x) => x.k), ['COAUT1']);
  assert.deepEqual(p.take({kind: 'TAGGED'}).posts.map((x) => x.k), ['TAGGD1']);
});

test('the reels tab has no user name and may lack the video', () => {
  const p = page({scripts: [{xdt_api__v1__clips__user__connection_v2: {edges: [{node: {media: {code: 'REEL01', pk: '5', user: {pk: '77'}, media_type: 2, ...pic('r')}}}], page_info: {has_next_page: false}}}]});
  const got = p.take({kind: 'REELS'});
  assert.deepEqual(got.posts.map((x) => [x.k, x.files[0].vid, x.files[0].u]), [['REEL01', true, '']]);
  assert.equal(got.next, false);
});

test('reads the older data shape', () => {
  const p = page({scripts: [{user: {edge_owner_to_timeline_media: {page_info: {has_next_page: true}, edges: [{node: {
    __typename: 'GraphSidecar', shortcode: 'OLD001', display_url: 'https://cdn/x.jpg', owner: me, dimensions: {width: 1, height: 2},
  }}]}}}]});
  const got = p.take();
  assert.deepEqual([got.posts[0].k, got.posts[0].full, got.next], ['OLD001', false, true]);
});

test('asks once for a story and keeps only the item in the link', async () => {
  const url = '/api/v1/feed/reels_media/?reel_ids=77';
  const body = JSON.stringify({reels: {77: {user: me, items: [{pk: '900', ...pic('s1')}, {pk: '901', ...clip('s2')}]}}});
  const p = page({path: '/stories/alo.test/901/', scripts: [{user: {pk: '77', full_name: 'A', username: 'alo.test'}}], answers: {[url]: [200, body]}});
  const ask = {kind: 'STORY', item: '901', story: true};
  assert.equal(p.take(ask).posts.length, 0);
  await settle();
  assert.deepEqual(p.take(ask).posts.map((x) => [x.k, x.user]), [['s901', 'alo.test']]);
  p.take(ask);
  assert.deepEqual(p.asked, [url]);
});

test('reports a refusal and forgets it once data comes again', async () => {
  const bad = 'https://www.instagram.com/api/v1/feed/user/77/';
  const good = 'https://www.instagram.com/graphql/query';
  const p = page({answers: {
    [bad]: [400, '{"message":"checkpoint_required","status":"fail"}'],
    [good]: [200, JSON.stringify(timeline([{code: 'AGAIN1', user: me, ...pic('g')}]))],
  }});
  await p.window.fetch(bad);
  await settle();
  assert.deepEqual([p.take().status, p.take().message], [400, 'checkpoint_required']);
  await p.window.fetch(good);
  await settle();
  assert.equal(p.take().status, 0);
});

test('a caption that mentions a check is no refusal', () => {
  const p = page({scripts: [timeline([{code: 'CAPTI1', user: me, caption: {text: 'login_required "status":"fail"'}, ...pic('q')}])]});
  assert.deepEqual([p.take().message, p.tags.length], ['', 1]);
});

test('Threads: own posts with media, not replies of others or plain text', () => {
  const post = (code, user, media) => ({thread_items: [{post: {code, pk: code, user, image_versions2: {candidates: []}, video_versions: null, carousel_media: null, ...media}}]});
  const p = page({path: '/@alo.test', scripts: [{data: {mediaData: {edges: [
    {node: post('TH0001', me, pic('t1'))}, {node: post('TH0002', me, {})}, {node: post('TH0003', {username: 'x'}, pic('t3'))}, {node: post('TH0004', me, clip('t4'))},
  ], page_info: {has_next_page: false}}}}]});
  assert.deepEqual(p.take({kind: 'THREADS'}).posts.map((x) => x.k), ['TH0001', 'TH0004']);
});

test('falls back to the links of the grid', () => {
  const link = (pathname, src) => ({pathname, querySelector: () => (src ? {src} : null)});
  const p = page({links: [link('/alo.test/p/LINK01/', 'https://cdn/l.jpg'), link('/alo.test/reel/LINK02/', 'https://cdn/m.jpg'), link('/alo.test/followers/', 'x'), link('/p/LINK03/', '')]});
  assert.equal(p.take().posts.length, 0);
  assert.deepEqual(p.take({links: true}).posts.map((x) => [x.k, x.full, x.files[0].vid]), [['LINK01', false, false], ['LINK02', false, true]]);
});

const kotlin = readFileSync(new URL('../../shared/src/main/kotlin/com/alo/downloader/engine/instagram/InstagramPageWork.kt', import.meta.url), 'utf8');
const postScript = /val SCRIPT = """([\s\S]*?)"""/.exec(kotlin)[1];

function post(pathname, host, data, known, canonical) {
  const asked = [];
  let now = 0;
  const window = {__aloList: known && {byKey: known}};
  const context = {
    window, BigInt, Date: {now: () => now}, location: {href: `https://${host}${pathname}`, pathname, hostname: host},
    document: {cookie: '', documentElement: {innerHTML: ''}, querySelector: () => (canonical ? {href: canonical} : null), querySelectorAll: () => (data ? [{textContent: JSON.stringify(data)}] : [])},
    fetch: (url) => { asked.push(url); return Promise.resolve({status: 200, text: () => Promise.resolve('{}')}); },
  };
  vm.createContext(context);
  // The app looks at the page twice a second.
  const run = () => { now += 500; return JSON.parse(vm.runInContext(postScript, context)); };
  return {run, asked};
}

test('one Threads post: the right one of the thread, without asking anything', () => {
  const thread = {data: {edges: [{node: {thread_items: [{post: {code: 'PARENT', user: me, ...pic('x')}}, {post: {code: 'WANTED', user: me, caption: {text: 'Hi'}, ...clip('y')}}]}}]}};
  const p = post('/@alo.test/post/WANTED', 'www.threads.com', thread);
  assert.deepEqual([p.run().item.code, p.run().item.files[0].v], ['WANTED', 'https://cdn/y.mp4']);
  const empty = post('/@alo.test/post/GONE01', 'www.threads.com', thread);
  for (let i = 0; i < 7; i++) assert.equal(empty.run().item, null);
  assert.deepEqual(empty.asked, []);
});

test('a Threads post that carries an Instagram post, and one with only text', () => {
  const thread = (extra) => ({thread_items: [{post: {code: 'WANTED', user: me, image_versions2: {candidates: []}, ...extra}}]});
  const p = post('/@alo.test/post/WANTED', 'www.threads.com', thread({text_post_app_info: {linked_inline_media: {code: 'IGPOST', ...clip('z')}}}));
  assert.deepEqual([p.run().item.code, p.run().item.files[0].v], ['WANTED', 'https://cdn/z.mp4']);
  assert.deepEqual(post('/t/WANTED', 'www.threads.com', thread({})).run().item.files, [{i: '', ih: 0, v: '', vh: 0, d: ''}]);
});

test("a Threads post's own page, next to related posts", () => {
  const data = {result: {data: {relatedPosts: {threads: [{thread_items: [{post: {code: 'OTHER1', user: me, ...pic('o')}}]}]},
    preview: {code: 'WANTED', media_type: 8, carousel_media: null, ...pic('small')},
    media: {code: 'WANTED', user: me, media_type: 8, ...pic('cover'), carousel_media: [{code: 'KID001', ...pic('k1')}, {code: 'KID002', media_type: 2, ...clip('k2')}]}}}};
  const item = post('/@alo.test/post/WANTED', 'www.threads.com', data).run().item;
  assert.deepEqual(item.files.map((f) => f.v || f.i), ['https://cdn/k1.jpg', 'https://cdn/k2.mp4']);
});

test('a share link is read by the address the page names, never by its own code', () => {
  const data = {related: {code: 'OTHER1', user: me, ...pic('o')}, media: {code: 'WANTED', user: me, ...pic('w')}};
  assert.equal(post('/share/FAKE12345', 'www.threads.com', data, null, 'https://www.threads.com/@alo.test/post/WANTED').run().item.code, 'WANTED');
  const waiting = post('/share/p/FAKE12345/', 'www.instagram.com', data);
  for (let i = 0; i < 12; i++) assert.equal(waiting.run().item, null);
  assert.deepEqual(waiting.asked, []);
});

test('an Instagram post falls back to what the page loaded, then asks once', () => {
  const known = {ABCDE1: {full: true, user: 'alo.test', cap: '', files: [{u: 'https://cdn/k.jpg', t: '', vid: false, h: 9}]}};
  const p = post('/p/ABCDE1/', 'www.instagram.com', null, known);
  for (let i = 0; i < 4; i++) p.run();
  assert.equal(p.run().item.files[0].i, 'https://cdn/k.jpg');
  const q = post('/p/ABCDE1/', 'www.instagram.com', null);
  for (let i = 0; i < 12; i++) q.run();
  assert.equal(q.asked.length, 1);
});

test('a video whose address the page does not have is not taken for a picture', () => {
  const known = {ABCDE1: {full: true, user: 'alo.test', cap: '', files: [{u: '', t: 'https://cdn/cover.jpg', vid: true, h: 9}]}};
  const p = post('/p/ABCDE1/', 'www.instagram.com', {xdt_api__v1__media__shortcode__web_info: {items: [{code: 'ABCDE1', user: me, media_type: 2, ...pic('c')}]}}, known);
  for (let i = 0; i < 12; i++) assert.equal(p.run().item, null);
  assert.equal(p.asked.length, 1);
});
