import re,sys
x=open(sys.argv[1]).read()
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?class="([^"]*)"[^>]*?package="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    t,c,p,d,a,b,cc,e=m.groups()
    if p!="de.oxa.touchwiz.launcher" or int(b)>int(sys.argv[2] if len(sys.argv)>2 else 900): continue
    print(f"[{a},{b}][{cc},{e}] {c.split('.')[-1]} {t[:25]!r} {d[:25]!r}")
