import {spawn} from 'node:child_process';
import {readFileSync, existsSync, mkdtempSync} from 'node:fs';
import {createServer} from 'node:http';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
const exes = process.argv.slice(2);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const seen = [];
const srv = createServer((q, s) => { seen.push(q.headers); s.setHeader('Accept-CH', 'Sec-CH-UA-Full-Version-List, Sec-CH-UA-Platform-Version'); s.end('<title>x</title><body>hi'); }).listen(0, '127.0.0.1');
await sleep(200);
const page = `http://127.0.0.1:${srv.address().port}/`;
async function run(exe, label, extra, override) {
  const dir = mkdtempSync(join(tmpdir(), 'alo probe 测试'));
  const t0 = Date.now();
  const p = spawn(exe, [`--user-data-dir=${dir}`, '--remote-debugging-port=0', '--no-first-run', '--no-default-browser-check', '--disable-extensions', ...extra], {stdio: 'ignore'});
  p.on('exit', (c) => console.log(label, 'exit', c, Date.now() - t0));
  const f = join(dir, 'DevToolsActivePort');
  for (let i = 0; i < 300 && !(existsSync(f) && readFileSync(f, 'utf8').includes('\n')); i++) await sleep(100);
  if (!existsSync(f)) { console.log(label, 'NO PORT'); p.kill(); return; }
  console.log(label, 'port after', Date.now() - t0);
  const [port, path] = readFileSync(f, 'utf8').split('\n');
  const ws = new WebSocket(`ws://127.0.0.1:${port}${path.trim()}`);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let id = 0; const wait = {};
  ws.onmessage = (m) => { const d = JSON.parse(m.data); if (d.id) wait[d.id]?.(d); };
  const send = (method, params = {}, sessionId) => new Promise((r) => { const n = ++id; wait[n] = r; ws.send(JSON.stringify({id: n, method, params, sessionId})); setTimeout(() => r('timeout ' + method), 8000); });
  console.log(label, JSON.stringify((await send('Browser.getVersion')).result));
  const all = (await send('Target.getTargets')).result.targetInfos;
  console.log(label, 'targets', JSON.stringify(all.map((t) => [t.type, t.url])));
  const made = await send('Target.createTarget', {url: 'about:blank', newWindow: true, width: 1280, height: 900});
  const s = (await send('Target.attachToTarget', {targetId: made.result.targetId, flatten: true})).result.sessionId;
  if (override) console.log(label, 'override', JSON.stringify(await send('Emulation.setUserAgentOverride', override, s)));
  await send('Page.navigate', {url: page}, s); await sleep(1500);
  const js = `(async()=>{var d=navigator.userAgentData?await navigator.userAgentData.getHighEntropyValues(['architecture','bitness','model','platformVersion','uaFullVersion','fullVersionList','wow64','formFactors']):null;return JSON.stringify({ua:navigator.userAgent,d,wd:navigator.webdriver,iw:innerWidth,ih:innerHeight,vis:document.visibilityState,focus:document.hasFocus()})})()`;
  console.log(label, 'page', (await send('Runtime.evaluate', {expression: js, awaitPromise: true}, s)).result?.result?.value);
  const h = seen.at(-1); console.log(label, 'headers', JSON.stringify(Object.fromEntries(Object.entries(h || {}).filter(([k]) => /user-agent|sec-ch|accept-lang/.test(k)))));
  console.log(label, 'bounds', JSON.stringify((await send('Browser.getWindowForTarget', {targetId: made.result.targetId})).result));
  await send('Browser.close'); await sleep(2500);
  if (p.exitCode === null) { console.log(label, 'STILL RUNNING'); p.kill(); }
}
for (const exe of exes) {
  const n = exe.includes('msedge') ? 'EDGE' : 'CHROME';
  await run(exe, `${n} app`, [`--app=${page}`]);
  await run(exe, `${n} hidden`, ['--headless=new']);
  await run(exe, `${n} hidden+flag`, ['--headless=new', '--user-agent=Mozilla/5.0 PROBE Chrome/1']);
  await run(exe, `${n} hidden+override`, ['--headless=new'], {userAgent: 'Mozilla/5.0 PROBE Chrome/1'});
}
process.exit(0);
