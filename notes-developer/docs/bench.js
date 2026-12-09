// Usage: node bench.js <file.html> <label>   -> prints JSON results
const {chromium}=require('playwright');
const file=process.argv[2],label=process.argv[3]||'run';
(async()=>{const b=await chromium.launch({args:['--enable-precise-memory-info']});
const ctx=await b.newContext({viewport:{width:1000,height:760},deviceScaleFactor:2});const p=await ctx.newPage();
const errs=[];p.on('pageerror',e=>errs.push(e.message));
await p.addInitScript(()=>{const raf=window.requestAnimationFrame.bind(window);window.__raf=[];window.__rafOn=false;
  window.requestAnimationFrame=cb=>raf(t=>{if(!window.__rafOn)return cb(t);const a=performance.now();cb(t);window.__raf.push(performance.now()-a)})});
await p.goto('file://'+file);await p.waitForTimeout(500);
await p.click('button[aria-label=New]');await p.click('text=New notebook');await p.click('dialog .btn.pri');await p.waitForTimeout(600);
const res=await p.evaluate(async()=>{
  const E=__nd.E,cv=document.getElementById('cv'),r=cv.getBoundingClientRect();const out={};
  const rnd=(()=>{let s=12345;return()=>(s=(s*1664525+1013904223)>>>0)/4294967296})();
  const mk=(n)=>{const a=[];for(let i=0;i<n;i++){const x0=40+rnd()*680,y0=40+rnd()*1000,pts=[];let ang=rnd()*6.28;for(let k=0;k<60;k++){ang+=(rnd()-.5)*.5;const px=(pts.length?pts[pts.length-1][0]:x0)+Math.cos(ang)*1.6,py=(pts.length?pts[pts.length-1][1]:y0)+Math.sin(ang)*1.6;pts.push([px,py,.3+rnd()*.5])}a.push({id:'s'+i,t:'s',b:'fountain',c:'#202923',w:2.4,o:1,p:pts})}return a};
  const pct=(a,q)=>{a=[...a].sort((x,y)=>x-y);return a.length?a[Math.min(a.length-1,Math.floor(a.length*q))]:0};
  const stats=a=>({n:a.length,med:+pct(a,.5).toFixed(3),p95:+pct(a,.95).toFixed(3),max:+Math.max(0,...a).toFixed(3)});
  const frame=()=>new Promise(r=>requestAnimationFrame(()=>r()));
  const pe=(type,x,y,pr)=>new PointerEvent(type,{pointerId:7,pointerType:'pen',isPrimary:true,clientX:r.left+x,clientY:r.top+y,pressure:pr,button:0,buttons:type==='pointerup'?0:1,bubbles:true,cancelable:true});
  for(const N of[0,200,1000,3000]){
    E.book.pages[0].objs=mk(N);E.fit='width';await frame();await frame();const cs=performance.now();if(__nd.R){__nd.R.ink.clear();__nd.R.paper.clear();__nd.R.exactF=0}__nd.draw();const coldMs=performance.now()-cs;__nd.draw();await frame();
    // writing: 1 stroke of 120 samples @ ~240Hz dispatched 4 per frame
    window.__raf.length=0;window.__rafOn=true;const hd=[];
    cv.dispatchEvent(pe('pointerdown',200,300,.5));
    let t0=performance.now();
    for(let i=1;i<=240;i++){const a=performance.now();cv.dispatchEvent(pe('pointermove',200+i*1.8,300+Math.sin(i/9)*40,.4+.3*Math.sin(i/20)));hd.push(performance.now()-a);if(i%4===0)await frame()}
    const a=performance.now();cv.dispatchEvent(pe('pointerup',650,300,0));const upT=performance.now()-a;
    await frame();window.__rafOn=false;
    const fr=[...window.__raf];
    // pure full-frame cost, steady state
    window.__raf.length=0;const fc=[];for(let i=0;i<20;i++){const s=performance.now();if(window.__nd.drawNow)window.__nd.drawNow();else if(window.__nd.draw)window.__nd.draw();fc.push(performance.now()-s)}
    // eraser pass: stroke eraser sweeping across the page
    E.tool='eraser';const ed=[];cv.dispatchEvent(pe('pointerdown',50,100,.5));
    for(let i=0;i<120;i++){const s=performance.now();cv.dispatchEvent(pe('pointermove',50+i*5,100+i*6,.5));ed.push(performance.now()-s)}
    const eu=performance.now();cv.dispatchEvent(pe('pointerup',650,800,0));const eupT=performance.now()-eu;
    E.tool='pen';
    const js0=performance.now(),sz=JSON.stringify(E.book).length,jsT=performance.now()-js0;
    out['N'+N]={coldOpenMs:+coldMs.toFixed(1),objs:E.book.pages[0].objs.length,moveHandler:stats(hd),rafFrameDuringWriting:stats(fr),upHandler:+upT.toFixed(2),fullFrame:stats(fc),eraserMoveHandler:stats(ed),eraserUp:+eupT.toFixed(2),jsonKB:Math.round(sz/1024),jsonMs:+jsT.toFixed(1)};
    E.book.pages[0].objs=[];
  }
  return out});
console.log(JSON.stringify({label,res,errs},null,1));await b.close()})();
