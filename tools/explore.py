import json,re,urllib.request,os
def get(u):
    r=urllib.request.Request(u,headers={"User-Agent":"alo-build",**({"Authorization":"Bearer "+os.environ["GH_TOKEN"]} if "api.github.com" in u else {})})
    return urllib.request.urlopen(r,timeout=60).read()
def rel(repo,n=8,pat="."):
    for x in json.loads(get(f"https://api.github.com/repos/{repo}/releases?per_page=60"))[:n]:
        print(repo,x["tag_name"],x["published_at"][:10])
        for a in x["assets"]:
            if re.search(pat,a["name"]): print("   ",a["name"],a["size"],a.get("digest"))
def t(f,*a,**k):
    try: f(*a,**k)
    except Exception as e: print("ERR",a,e)
def pyorg():
    v=re.findall(r'href="(3\.15\.\d+)/"',get("https://www.python.org/ftp/python/").decode()); print(sorted(set(v),key=lambda s:int(s.split(".")[2])))
    for x in sorted(set(v),key=lambda s:int(s.split(".")[2]))[-2:]:
        print(x,re.findall(r'href="(python-[^"]*embed-amd64[^"]*)"',get(f"https://www.python.org/ftp/python/{x}/").decode()))
t(pyorg)
t(rel,"yt-dlp/FFmpeg-Builds",40,r"win64-gpl|checksums")
t(rel,"BtbN/FFmpeg-Builds",45,r"n\d.*win64-gpl.*|checksums")
t(rel,"GyanD/codexffmpeg",3)
t(rel,"aria2/aria2",2,"win-64")
t(rel,"quickjs-ng/quickjs",2,"win|qjs")
t(rel,"denoland/deno",2,"x86_64-pc-windows-msvc")
t(lambda: print(re.findall(r'quickjs-win[^"<>]*',get("https://bellard.org/quickjs/binary_releases/").decode())[-8:]))
