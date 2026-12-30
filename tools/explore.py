import hashlib,io,json,re,subprocess,sys,tempfile,time,urllib.request,zipfile,os
def get(u): return urllib.request.urlopen(urllib.request.Request(u,headers={"User-Agent":"Mozilla/5.0"}),timeout=90).read()
s=open("tools/desktop-bundle.py",encoding="utf-8").read()
for name,u in [("python","https://www.python.org/ftp/python/3.15.3/python-3.15.3-embed-amd64.zip"),("aria2","https://github.com/aria2/aria2/releases/download/release-1.37.0/aria2-1.37.0-win-64bit-build1.zip")]:
    h=hashlib.sha256(get(u)).hexdigest(); print("HASH",name,h); s=s.replace('"?"','"%s"'%h,1)
sp=get("https://www.python.org/ftp/python/3.15.3/python-3.15.3-embed-amd64.zip.spdx.json").decode(); print("SPDX",re.findall(r'checksumValue"\s*:\s*"([0-9a-f]{64})"',sp)[:3])
open("tools/desktop-bundle.py","w",encoding="utf-8").write(s)
if "bench" in sys.argv:
    subprocess.run([sys.executable,"-m","pip","install","-q","yt-dlp-ejs==0.9.0"],check=True)
    import yt_dlp_ejs.yt.solver as so
    d=tempfile.mkdtemp()
    def z(u,n):
        with zipfile.ZipFile(io.BytesIO(get(u))) as f: f.extractall(os.path.join(d,n)); print(n,[(i.filename,i.file_size) for i in f.infolist()][:14])
        return os.path.join(d,n)
    def exe(u,n):
        p=os.path.join(d,n); open(p,"wb").write(get(u)); return p
    g="https://github.com/quickjs-ng/quickjs/releases/download/"
    rt={"ng19":[exe(g+"v0.19.0/qjs-windows-x86_64.exe","q19.exe"),"--script"],"ng18":[exe(g+"v0.18.0/qjs-windows-x86_64.exe","q18.exe"),"--script"],
        "deno":[z("https://github.com/denoland/deno/releases/download/v2.9.10/deno-x86_64-pc-windows-msvc.zip","deno")+"/deno.exe","run","--no-npm","--cached-only","--no-remote","--no-lock","--node-modules-dir=none","--no-config","--no-prompt"]}
    try: rt["bellard"]=[z("https://bellard.org/quickjs/binary_releases/quickjs-win-x86_64-2026-06-04.zip","qb")+"/qjs.exe","--script"]
    except Exception as e: print(e)
    pid=re.search(r"player\\?/([0-9a-f]{8})\\?/",get("https://www.youtube.com/iframe_api").decode()).group(1); print("player",pid)
    for kind in ["player_ias.vflset/en_US/base.js","player_es6.vflset/en_US/base.js"]:
        js=get(f"https://www.youtube.com/s/player/{pid}/{kind}").decode(); print(kind,len(js))
        data={"type":"player","player":js,"requests":[{"type":"n","challenges":["ZdZIqFPQK-Ty8wId"]},{"type":"sig","challenges":["gN7a-hudCuAuPH6fByOk1_GNXN0yNMHShjZXS2VOgsEItAJz0tipeavEOmNdYN-wUtcEqD3bCXjc0iyKfAyZxCBGgIARwsSdQfJ2CJtt"]}],"output_preprocessed":True}
        code=f'''{so.lib()}
function require(name) {{ const result = (lib?.lib ?? lib)[name]; if (!result) throw name; return result; }}
if (typeof structuredClone !== "function") {{ function structuredClone(x) {{ return JSON.parse(JSON.stringify(x)); }} }}
{so.core()}
console.log(JSON.stringify(jsc.default({json.dumps(data)})));'''
        p=os.path.join(d,"in.js"); open(p,"w",encoding="utf-8").write(code)
        for n,c in rt.items():
            for i in range(2):
                t=time.time(); r=subprocess.run(c+[p],capture_output=True,text=True,encoding="utf-8")
                o=r.stdout
                try: o=json.loads(o); o=str(o.get("responses",o))
                except Exception: pass
                print(f"BENCH {kind[:10]} {n} {time.time()-t:.1f}s",o[:230],r.stderr[:200])
