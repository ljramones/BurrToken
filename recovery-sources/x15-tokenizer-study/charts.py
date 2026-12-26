"""Static, script-free figures derived from the exported counts."""
from pathlib import Path
from html import escape
import csv
root=Path(__file__).resolve().parent
def rows(name):
    with open(root/(name+'.csv')) as f:return list(csv.DictReader(f))
navy='#132e47';teal='#00776c';gold='#b55213';blue='#335da9';gray='#516679'
def begin(title,subtitle,h):
    global out
    out=[f'<svg xmlns="http://www.w3.org/2000/svg" width="1100" height="{h}" viewBox="0 0 1100 {h}" role="img">',
         '<title>'+escape(title)+'</title><desc>'+escape(subtitle)+'</desc>',
         '<rect width="100%" height="100%" fill="#ffffff"/>',
         '<g font-family="Helvetica,Arial,sans-serif">']
    label(36,42,title,25,navy,'start',700);label(36,69,subtitle,16,gray)
def label(x,y,t,size=15,c=navy,a='start',w=400):
    out.append(f'<text x="{x}" y="{y}" font-size="{size}" fill="{c}" text-anchor="{a}" font-weight="{w}">{escape(str(t))}</text>')
def line(x,y,z,t,color,width=1,dash=''):
    out.append(f'<line x1="{x}" y1="{y}" x2="{z}" y2="{t}" stroke="{color}" stroke-width="{width}" stroke-dasharray="{dash or "none"}"/>')
def end(name):
    (root/(name+'.svg')).write_text('\n'.join(out+['</g></svg>'])+'\n')
def curves():
    begin('Position savings by rule budget','Seed 777  /  Byte-matched development requests  /  Percentage of original IDs removed, BOS included',530)
    for x,txt,c in [(38,'D   Dynamic',teal),(234,'B   Frequency',blue),(440,'C   Fixed dictionary',gold),(713,'Piece ceiling',gray)]:
        line(x,104,x+33,104,c,3,'5 4' if c==gray else '')
        label(x+43,109,txt,16,c,'start',600)
    budgets=['0','1','2','4','8','16','32','64','128','256']
    for col,depth in enumerate(['4K','32K']):
        x=75+col*535
        a={(r['arm'],r['K']):r for r in rows('curves') if r['cohort']=='external' and r['domain']=='All' and r['depth']==depth}
        label(x,155,depth+'   /   '+a['D','0']['docs']+' requests',19,navy,'start',700)
        def y(v):return round(449-18.8*float(v),2)
        for val in (0,3,6,9,12):
            line(x,y(val),x+423,y(val),'#d9e2eb')
            label(x-12,y(val)+5,str(val)+'%',14,gray,'end')
        top=float(a['D','0']['ceiling_pct'])
        line(x,y(top),x+423,y(top),gray,1.6,'5 4')
        label(x+420,y(top)-7,f'{top:.2f}%',14,gray,'end')
        for i,k in enumerate(budgets):label(x+47*i,474,k,14,gray,'middle')
        label(x+211,506,'Rule budget K',16,gray,'middle')
        for arm,color in [('C',gold),('B',blue),('D',teal)]:
            pts=[(x+47*i,y(a[arm,k]['pct'])) for i,k in enumerate(budgets)]
            for (xx,yy),(xxx,yyy) in zip(pts,pts[1:]):line(xx,yy,xxx,yyy,color,3)
            for xx,yy in pts:out.append(f'<circle cx="{xx}" cy="{yy}" r="3.5" fill="{color}"/>')
    end('curves')
def prefix():
    begin('How much stable prefix is lost after a safe append?','All base IDs survive the append. Each bar shows the share of previously stable compressed positions lost to reranking.',478)
    data={(r['depth'],r['K'],r['mode']):r for r in rows('prefix-summary') if r['domain']=='All' and r['case']=='safe'}
    for j in range(5):
        x=184+j*145;line(x,125,x,392,'#d9e2eb');label(x,113,str(j*25)+'%',14,gray,'middle')
    label(878,105,'Frozen loss',15,teal,'middle',600);label(1007,105,'Saving cost',15,teal,'middle',600)
    for i,(d,k) in enumerate([('4K','32'),('4K','128'),('32K','32'),('32K','128')]):
        cy=155+i*68;row=data[d,k,'whole'];f=data[d,k,'freeze'];v=float(row['extra_pct'])
        label(38,cy+5,d+'  /  K '+k,17,navy,'start',600)
        out.append(f'<rect x="184" y="{cy-15}" width="{v*5.8:.2f}" height="30" rx="3" fill="{gold}"/>')
        label(184+5.8*v-9,cy+5,f'{v:.1f}%',15,'white','end',600)
        label(878,cy+5,'0%',17,teal,'middle',600)
        label(1007,cy+5,'%.2f pp'%float(f['loss_pp']),17,teal,'middle',600)
    label(36,425,'16 safe appends per depth. Frozen runs reserve half the rule budget for the prefix and spend the balance on the suffix.',15,gray)
    label(36,450,'Saving cost is the reduction forgone on the complete request, in percentage points. The cache measure is structural.',15,gray)
    end('prefix-loss')
if __name__=='__main__':curves();prefix()
