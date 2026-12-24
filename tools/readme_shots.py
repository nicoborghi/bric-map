#!/usr/bin/env python3
"""Schermate del README: interfaccia vera dai test, mappa vera della Liguria disegnata da MapLibre GL JS con lo stile dell'app.

Uso:  BRIC_DATA=<cartella dati> python tools/readme_shots.py     (scrive docs/schermate.webp; serve playwright con Chromium)
"""
import http.server, json, os, re, shutil, subprocess, threading
from pathlib import Path
from urllib.parse import unquote

from PIL import Image
from playwright.sync_api import sync_playwright

DATA = Path(os.environ["BRIC_DATA"])
REPO = Path(__file__).resolve().parent.parent
TMP = DATA / "work" / "readme"
ASSETS = REPO / "app/src/main/assets"
OUT = REPO / "app/build/schermate"
BOX = (8.95, 44.20, 9.45, 44.50)
# nome: larghezza e altezza del riquadro in dp, margini (sopra, sotto) coperti dall'interfaccia
VISTE = {"tappe": (412, 892, 100, 240), "percorso": (412, 300, 24, 24), "cammino": (412, 552, 24, 24)}


class Server(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_GET(self):
        root, _, rest = unquote(self.path.split("?")[0]).lstrip("/").partition("/")
        f = {"d": DATA / "out/liguria", "a": ASSETS, "t": TMP}.get(root, TMP) / rest
        if not f.is_file():
            return self.send_error(404)
        n = f.stat().st_size
        r = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        a, b = (int(r[1]), min(int(r[2] or n - 1), n - 1)) if r else (0, n - 1)
        self.send_response(206 if r else 200)
        self.send_header("Content-Type", {".html": "text/html", ".png": "image/png", ".json": "application/json"}.get(f.suffix, "application/octet-stream"))
        if r:
            self.send_header("Content-Range", f"bytes {a}-{b}/{n}")
        self.send_header("Content-Length", str(b - a + 1))
        self.end_headers()
        with open(f, "rb") as h:
            h.seek(a)
            self.wfile.write(h.read(b - a + 1))


PAGE = """<!DOCTYPE html><link href="https://unpkg.com/maplibre-gl@5/dist/maplibre-gl.css" rel=stylesheet>
<script src="https://unpkg.com/maplibre-gl@5/dist/maplibre-gl.js"></script><script src="https://unpkg.com/pmtiles@4/dist/pmtiles.js"></script>
<body style="margin:0"><div id=m style="width:100vw;height:100vh"></div><script>
window.errs=[];maplibregl.addProtocol('pmtiles',new pmtiles.Protocol().tile);
(async()=>{const V=VISTA,O=location.origin,r=await(await fetch('/t/percorso.json')).json(),ids=await(await fetch('/t/simboli.json')).json();
const st=JSON.parse((await(await fetch('/a/style-light.json')).text()).replace('{WORLD}','pmtiles://'+O+'/a/mondo.pmtiles').replace('{MAP}','pmtiles://'+O+'/d/liguria.pmtiles').replace('{RELIEF}','pmtiles://'+O+'/d/liguria-rilievo.pmtiles').replace('asset://fonts',O+'/a/fonts').replaceAll('"{OUTLINE}"','{"type":"Polygon","coordinates":[[[7.35,43.7],[10.25,43.7],[10.25,44.75],[7.35,44.75],[7.35,43.7]]]}'));
// i simboli devono esserci prima degli strati che li usano
const sim=st.layers.filter(l=>l.type=='symbol');st.layers=st.layers.filter(l=>l.type!='symbol');
const pts=V.n=='tappe'?r.tratto:r.tutto,b=new maplibregl.LngLatBounds();pts.forEach(p=>b.extend(p));
const map=window.map=new maplibregl.Map({container:'m',style:st,bounds:b,fitBoundsOptions:{padding:{top:V.top+24,bottom:V.bot+24,left:34,right:34}},attributionControl:false,fadeDuration:0,pixelRatio:2});
map.on('error',e=>errs.push(''+(e.error&&e.error.message||e.error)));
const vuota=new ImageData(24,24);
map.on('styleimagemissing',e=>{if(!map.hasImage(e.id)){errs.push('manca '+e.id);map.addImage(e.id,vuota)}});
map.on('style.load',async()=>{
 await Promise.all(ids.map(async(id,i)=>{try{const im=await map.loadImage('/t/simboli/'+i+'.png');if(!map.hasImage(id))map.addImage(id,im.data,{pixelRatio:2})}catch(x){if(!map.hasImage(id))map.addImage(id,vuota)}}));
 const L=(id,c,col,w,o=1)=>{if(!map.getSource(id))map.addSource(id,{type:'geojson',data:{type:'Feature',properties:{},geometry:{type:'LineString',coordinates:c}}});map.addLayer({id:id+w,type:'line',source:id,layout:{'line-cap':'round','line-join':'round'},paint:{'line-color':col,'line-width':w,'line-opacity':o}})};
 const P=(id,f,paint)=>{map.addSource(id,{type:'geojson',data:{type:'FeatureCollection',features:f.map(([c,p])=>({type:'Feature',properties:p,geometry:{type:'Point',coordinates:c}}))}});map.addLayer({id,type:'circle',source:id,paint})};
 const W={'circle-stroke-color':'#FFFFFF','circle-stroke-width':2.5},todo=V.n=='cammino'?r.resto:pts;
 if(V.n=='cammino')L('done',r.fatto,'#7F9A99',5,.85);
 L('todo',todo,'#FFFFFF',9);L('todo',todo,'#0F6466',5.5);
 sim.forEach(l=>map.addLayer(l));
 P('ends',[[pts[pts.length-1],{c:'#B8492A'}],[pts[0],{c:'#0F6466'}]],{'circle-radius':6.5,'circle-color':['get','c'],...W});
 if(V.n=='cammino')P('pos',[[r.qui,{}]],{'circle-radius':9,'circle-color':'#0F8C8F','circle-stroke-color':'#FFFFFF','circle-stroke-width':3.5});
 if(V.n=='tappe'){P('stops',r.tappe.map((p,i)=>[p,{n:''+(i+1)}]),{'circle-radius':13,'circle-color':'#0F6466',...W});
  map.addLayer({id:'sn',type:'symbol',source:'stops',layout:{'text-field':['get','n'],'text-font':['NotoSansMedium'],'text-size':13,'text-allow-overlap':true,'text-ignore-placement':true},paint:{'text-color':'#FFFFFF'}})}
 map.once('idle',()=>window.done=1);map.triggerRepaint();
 // in mare aperto le tile del rilievo non esistono e GL JS le aspetta per sempre: bastano le altre fonti, ferme da 4 secondi
 let ok=0;setInterval(()=>{ok=['world','cover','map'].every(k=>map.isSourceLoaded(k))?ok+1:0;if(ok>7)window.done=1},500)})})().catch(e=>{errs.push(''+e);window.done=1})</script>"""


def test(filtro):
    subprocess.run([REPO / "gradlew", "-q", ":app:testDebugUnitTest", "--rerun", "--tests", filtro], cwd=REPO, env={**os.environ, "BRIC_README": str(TMP)}, check=True)


def main():
    shutil.rmtree(TMP, ignore_errors=True)
    TMP.mkdir(parents=True)
    syms = set()
    for riga in open(DATA / "work/liguria/trails.geojson"):
        if riga.startswith('{"type": "Feature"'):
            f = json.loads(riga.rstrip().rstrip(","))
            if f["properties"]["sym"] and any(BOX[0] < x < BOX[2] and BOX[1] < y < BOX[3] for x, y in f["geometry"]["coordinates"]):
                syms.add("osmc|" + f["properties"]["sym"])
    ids = sorted(syms) + ["poi|" + k for k in ("view", "water_unknown", "water", "saddle", "bivouac", "hut", "peak")]
    (TMP / "simboli.txt").write_text("\n".join(ids))
    (TMP / "simboli.json").write_text(json.dumps(ids))
    test("*ScreenshotTest.readme 1*")
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Server)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    with sync_playwright() as p:
        b = p.chromium.launch(args=["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader"])
        viste = {}
        for n, (w, h, top, bot) in VISTE.items():
            (TMP / f"{n}.html").write_text(PAGE.replace("VISTA", json.dumps({"n": n, "top": top, "bot": bot})))
            g = viste[n] = b.new_page(viewport={"width": w, "height": h}, device_scale_factor=2)
            g.on("pageerror", lambda e, n=n: print(n, "errore", e))
            g.goto(f"http://127.0.0.1:{srv.server_port}/t/{n}.html")
        for n, g in viste.items():
            g.bring_to_front()
            try:
                g.wait_for_function("window.done", timeout=25000)
            except Exception:
                print(n, "non finita", g.evaluate("[window.errs, window.map && map.loaded(), window.map && map.areTilesLoaded(), window.map && map.isStyleLoaded()]"))
                raise
            print(n, g.evaluate("[...new Set(window.errs)]")[:8])
            g.screenshot(path=TMP / f"mappa-{n}.png")
        b.close()
    test("*ScreenshotTest.readme*")
    ims = [Image.open(OUT / f"readme-{n}.png").convert("RGB") for n in VISTE]
    ims = [i.resize((540, round(i.height * 540 / i.width)), Image.LANCZOS) for i in ims]
    o = Image.new("RGBA", (540 * 3 + 48, ims[0].height))
    for k, i in enumerate(ims):
        o.paste(i, (k * 564, 0))
    o.save(REPO / "docs/schermate.webp", quality=88, method=6)
    print("docs/schermate.webp", (REPO / "docs/schermate.webp").stat().st_size // 1024, "kB")


if __name__ == "__main__":
    main()
