import re
p='css/app.css'; s=open(p,encoding='utf-8',newline='').read(); nl='\r\n' if '\r\n' in s else '\n'
s,n=re.subn(r'(\.node \{[^\n]*border-radius: )var\(--radius\)',r'\1var(--radius-pill)',s); assert n==1
a='  .nav { order: 1; width: 100%; height: 44px; align-items: center; justify-content: space-between; }'+nl
assert a in s
s=s.replace(a,a.replace('justify-content','gap: 0; justify-content')+'  .nav a { padding: 6px 4px; font-size: var(--text-sm); }'+nl+'  .nav a::after { left: 4px; right: 4px; }'+nl)
open(p,'w',encoding='utf-8',newline='').write(s)
