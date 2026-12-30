import glob,sys,xml.etree.ElementTree as E
for f in glob.glob(sys.argv[1]+"/*Engine*.xml")+glob.glob(sys.argv[1]+"/*Crash*.xml"):
    r=E.parse(f).getroot()
    for c in r.iter("testcase"):
        x=c.find("failure"); x=c.find("error") if x is None else x
        print("FAIL" if x is not None else "SKIP" if c.find("skipped") is not None else "ok", c.get("time"), c.get("name")); 
        if x is not None: print("    ",(x.text or "")[:1800])
    print(r.findtext("system-out")[:int(sys.argv[2]) if len(sys.argv)>2 else 1500])
