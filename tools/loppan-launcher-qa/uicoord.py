import re,sys,xml.etree.ElementTree as ET
p,needle=sys.argv[1:3]
r=ET.parse(p)
for n in r.iter('node'):
 candidates=(n.get('text',''),n.get('content-desc',''),n.get('resource-id',''))
 if any(needle.lower() in v.lower() for v in candidates):
  a=list(map(int,re.findall(r'\d+',n.get('bounds',''))))
  if len(a)==4 and a[2]>a[0] and a[3]>a[1]:
   if len(sys.argv)>3: print(*a)
   else: print((a[0]+a[2])//2,(a[1]+a[3])//2)
   break
else: sys.exit(1)
