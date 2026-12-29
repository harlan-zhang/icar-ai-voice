'use strict';

// Seeded silhouettes keep each miniature landscape stable across redraws.
function landscape(canvas, index) {
  const ctx = canvas.getContext('2d');
  const w = canvas.width = 640, h = canvas.height = 360;
  let seed = 133 + index;
  const random = () => (seed = seed * 16807 % 2147483647) / 2147483647;
  const [sky, haze, light, ridge] = [
    ['#082027','#72d2bd','#c7ffdf','#123e40'],
    ['#382626','#fdad59','#fff3c4','#5c3426'],
    ['#0a183d','#80c7ff','#edfcff','#243f71']
  ][index];
  const atmosphere = ctx.createLinearGradient(0,0,0,240);
  atmosphere.addColorStop(0,sky);
  atmosphere.addColorStop(1,haze);
  ctx.fillStyle = atmosphere;
  ctx.fillRect(0,0,w,h);
  for (let i=0;i<140;i++) {
    ctx.fillStyle = 'rgba(255,255,255,' + random() * .72 + ')';
    ctx.fillRect(random()*w,random()*155,random()*3,1.7);
  }
  if (index === 0) {
    for (let x=0;x<w;x++) {
      const edge = 112 + 39*Math.sin(x/85) + 12*Math.cos(x/42);
      const beam = ctx.createLinearGradient(x,edge-170,x,edge+10);
      beam.addColorStop(0,'#40f2ac00');
      beam.addColorStop(.89,'#62ffbf');
      beam.addColorStop(1,'#b8ffe000');
      ctx.globalAlpha = .3 + random()*.18 + Math.sin(x/18)*.07;
      ctx.fillStyle = beam;
      ctx.fillRect(x,0,1,edge+10);
    }
    ctx.globalAlpha = 1;
  } else {
    const x = index === 1 ? 426 : 366, y = index===1 ? 134 : 89;
    const glow = ctx.createRadialGradient(x,y,0,x,y,238);
    glow.addColorStop(0,light);
    glow.addColorStop(1,haze+'00');
    ctx.fillStyle = glow;
    ctx.fillRect(0,0,w,h);
    ctx.fillStyle = light;
    ctx.beginPath();
    ctx.arc(x,y,index===1?49:19,0,Math.PI*2);
    ctx.fill();
  }
  for (let i=0;i<6;i++) {
    let edge = [];
    for(let x=0;x<=w;x+=80) edge.push(163 + i*26 + (random()-.5)*104);
    if(index===2 && i===1) edge = [152,195,143,94,186,157,53,138,169];
    if(index===1 && i===2) edge = [117,125,180,165,235,246,220,150,142];
    for(const step of [40,20,10,5,2,1]) {
      const next = [edge[0]];
      for(let j=1;j<edge.length;j++) next.push((edge[j]+edge[j-1])/2 + (random()-.5)*step*.7,edge[j]);
      edge = next;
    }
    const fill = ctx.createLinearGradient(0,100,0,330);
    fill.addColorStop(0,ridge);
    fill.addColorStop(1,i<3?haze:'#061016');
    ctx.globalAlpha = .55+i*.09;
    ctx.fillStyle = fill;
    ctx.beginPath();ctx.moveTo(0,h);
    edge.forEach((y,x)=>ctx.lineTo(x*w/(edge.length-1),y));
    ctx.lineTo(w,h);ctx.fill();
    if (index===2 && i===1) {
      for (let j=2;j<edge.length;j++) {
        const x = j*w/(edge.length-1);
        ctx.globalAlpha = edge[j]<edge[j-2] ? .63 : .14;
        ctx.fillStyle = light;
        ctx.beginPath();ctx.moveTo(x-2,edge[j]);ctx.lineTo(x,edge[j]);
        ctx.lineTo(x-random()*68,edge[j]+random()*65);ctx.fill();
      }
    }
  }
}

const MAX_DIAMETER=224;
const TAU = Math.PI*2;
const motion = matchMedia('(prefers-reduced-motion: reduce)');
const alpha = (hex,opacity)=>hex+Math.round(Math.max(0,Math.min(1,opacity))*255).toString(16).padStart(2,'0');
// The sphere uses a refracted lower rim, soft key light and moving caustics.
function glassOrb(g,r,style,state,level,t) {
  const {mint,rose,amber,muted,rings,glow}=style;
  const key=[mint,mint,amber,muted][state], edge=[mint,rose,'#908CFF',muted][state];
  const listening=state===1;
  const s=glow/100;
  g.save();g.scale(r,r);
  function blob(x,y,radius,colors) {
    const gradient=g.createRadialGradient(x,y,0,x,y,radius);
    colors.forEach((color,i)=>gradient.addColorStop(i/(colors.length-1),color));
    g.fillStyle=gradient;
    g.fillRect(x-radius,y-radius,radius*2,radius*2);
  }
  g.save();
  g.translate(0,1.335);g.scale(1,.145);
  blob(0,0,1.18,[alpha(key,s*.68),alpha(edge,s*.17),key+'00']);
  g.restore();
  g.translate(0,.032*Math.sin(t*1.55));
  blob(0,0,1.62,[alpha(key,s),alpha(key,s*.24),key+'00']);
  const ribbon=g.createLinearGradient(-1.8,0,1.8,0);
  ribbon.addColorStop(0,edge+'00');ribbon.addColorStop(.22,edge);
  ribbon.addColorStop(.74,key);ribbon.addColorStop(1,key+'00');
  g.strokeStyle=ribbon;
  if(listening) {
    for(let j=0;j<rings*6;j++) {
      const u=j/(rings*6);
      g.globalAlpha=.21+.45*u;
      g.lineWidth=.006;
      g.beginPath();
      for(let i=0;i<=180;i++) {
        const a=i/180*TAU;
        const rad=1+.36*u*level+.09*u+level*(.11*Math.sin(a*4+t*2+u*4)+.072*Math.cos(a*7-t*3-u*3));
        g.lineTo(Math.cos(a)*rad*(1+u*.36),Math.sin(a)*rad);
      }
      g.closePath();g.stroke();
    }
  } else {
    for(let j=0;j<rings;j++) {
      g.beginPath();
      g.ellipse(0,0,1.06+j*.047+level*.27,1.03+j*.032+level*.16,j*.8+t*.12,0,TAU);
      g.globalAlpha=(.32-j*.048)*(state===3?.52:1);
      g.lineWidth=.009;g.stroke();
    }
  }
  g.globalAlpha=1;
  const k=1+level*.055;g.scale(k,k);
  g.save();
  g.beginPath();g.arc(0,0,1,0,TAU);g.clip();
  g.fillStyle=state===3?'#29303b':'#153041';g.fillRect(-1,-1,2,2);
  blob(-.53,-.7,1.48,['#efffff',alpha(edge,.79),edge+'00']);
  blob(.66,.69,1.21,[key,alpha(key,.53),key+'00']);
  blob(-.08,.2,1.16,['#06142f88','#0b243d39','#00000000']);
  blob(0,0,1,[key+'00',key+'00',key+'04',key+'10',alpha(key,.63)]);
  const rim=g.createRadialGradient(0,0,.83,0,0,1);
  rim.addColorStop(0,'#ffffff00');rim.addColorStop(.72,'#ffffff0c');rim.addColorStop(1,'#ffffff98');
  g.fillStyle=rim;g.fillRect(-1,-1,2,2);
  g.save();
  g.rotate(-.78+.04*Math.sin(t));
  const spec=g.createLinearGradient(0,-1,0,.2);
  spec.addColorStop(0,'#ffffff9c');spec.addColorStop(.68,'#ffffff19');spec.addColorStop(1,'#ffffff02');
  g.fillStyle=spec;g.beginPath();g.ellipse(0,-.36,.76,.58,0,0,TAU);g.fill();
  g.scale(1,.56);blob(-.05,-1.39,.24,['#ffffffee','#ffffff29','#ffffff00']);
  blob(.05,1.57,.38,['#ffffffbd','#ffffff1a','#ffffff00']);
  g.restore();g.restore();
  g.fillStyle='#F4FDFF';g.strokeStyle='#EFFAFF';g.lineWidth=.068;g.lineCap='round';
  if (state===2) {
    for(const x of [-.234,.06]){g.beginPath();g.roundRect(x,-.32,.174,.64,.087);g.fill()}
  } else if(state!==3) {
    g.beginPath();g.roundRect(-.175,-.44,.35,.57,.175);g.fill();
    g.beginPath();g.moveTo(-.286,-.035);g.arc(0,-.035,.286,Math.PI,0,true);
    g.moveTo(0,.26);g.lineTo(0,.434);g.moveTo(-.15,.434);g.lineTo(.15,.434);g.stroke();
  } else {
    g.fillStyle=mint;g.strokeStyle='#0B1220';g.lineWidth=.038;
    g.translate(.69,.7);g.beginPath();g.roundRect(-.36,-.25,.72,.5,.25);g.fill();g.stroke();
    g.rotate(-.75);
    for(const x of [-.18,.012]){g.beginPath();g.roundRect(x,-.072,.168,.144,.071);g.stroke()}
    g.beginPath();g.moveTo(-.06,0);g.lineTo(.06,0);g.stroke();
  }
  g.restore();
}
function paintDial(canvas, style, state, amplitude, time, ratio) {
  const w = canvas.clientWidth, h = canvas.clientHeight;
  if (!w || !h) return;
  // In the cockpit CSS pixels are scaled from the original 1230 px artboard.
  const dpr = Math.min(2,devicePixelRatio);
  if (canvas.width!==Math.round(w*dpr) || canvas.height!==Math.round(h*dpr)) {
    canvas.width=Math.round(w*dpr);
    canvas.height=Math.round(h*dpr);
  }
  const g=canvas.getContext('2d');
  g.setTransform(dpr,0,0,dpr,canvas.width/2,canvas.height/2);
  g.clearRect(-w/2,-h/2,w,h);
  const {theme, size, rings, glow, mint, rose, amber, muted}=style;
  const color=[mint,rose,amber,muted][state];
  const listening=state===1, speaking=state===2;
  const level=listening ? amplitude : speaking ? .32+.22*Math.sin(time*3.2) : 0;
  // Use one scale for the full diameter range, including the largest slider steps.
  const fit=Math.min(1,h/(MAX_DIAMETER*ratio*1.68),w/(MAX_DIAMETER*ratio*1.82));
  const r=size*ratio*fit/2;
  const breathe=1+level*.045*Math.cos(time*5);
  const angular=theme===1;
  if(theme===2) return glassOrb(g,r,style,state,level,time);
  function path(radius) {
    g.beginPath();
    if (!angular) g.arc(0,0,radius,0,TAU);
    else {
      const d=radius*.91, c=d*.64;
      g.moveTo(-c,-d);g.lineTo(c,-d);g.lineTo(d,-c);g.lineTo(d,c);
      g.lineTo(c,d);g.lineTo(-c,d);g.lineTo(-d,c);g.lineTo(-d,-c);g.closePath();
    }
  }
  function disk(radius,fill,stroke,width=1) {
    path(radius);
    if(fill){g.fillStyle=fill;g.fill()}
    if(stroke){g.strokeStyle=stroke;g.lineWidth=width;g.stroke()}
  }
  function gradient(x,y,u,v,stops) {
    const result=g.createLinearGradient(x,y,u,v);
    stops.forEach((stop,i)=>result.addColorStop(i/(stops.length-1),stop));
    return result;
  }
  const shine = glow/100*(1+level*.38);
  const aura=g.createRadialGradient(0,0,r*.5,0,0,r*2.12);
  aura.addColorStop(0,alpha(color,shine*.69));
  aura.addColorStop(.42,alpha(color,shine*.19));
  aura.addColorStop(1,alpha(color,0));
  g.fillStyle=aura;g.fillRect(-w/2,-h/2,w,h);
  // Side waves grow with RMS. The envelope vanishes at the preview edges.
  const wave=gradient(-w/2,0,w/2,0,[color+'00',color,color,color,color+'00']);
  g.strokeStyle=wave;
  const energy=(.32+level*.76)*r;
  if(angular) {
    for(let x=-w/2;x<w/2;x+=7) {
      const length=energy*(.55+.36*Math.sin(x/31+time*4)+.15*Math.cos(x/7-time*3))*Math.cos(x/w*Math.PI);
      g.lineWidth=3;g.beginPath();g.moveTo(x,-length);g.lineTo(x,length);g.stroke();
    }
  } else {
    const lines=21;
    for(let j=0;j<lines;j++) {
      const f=j/(lines-1);
      g.globalAlpha=(.12+.44*f**4)*(state===3?.35:1);
      g.lineWidth=j===lines-1?1.5:.78;
      g.beginPath();
      for(let x=-w/2;x<=w/2;x+=2) {
        const t=x/w;
        const y=Math.sin(t*17+f*2.9+time*3)*Math.sin((t+.5)*Math.PI)
          + .29*Math.cos(t*33-f*4-time*4);
        g.lineTo(x,y*energy*1.1*(.78+.41*Math.cos(t*21+f*5)));
      }
      g.stroke();
    }
  }
  g.globalAlpha=1;
  g.save();
  g.scale(breathe,breathe);
  for(let i=0;i<rings;i++) {
    const fraction=(i+1)/rings;
    const scale=1.035+fraction*(.38+level*.105);
    g.save();
    disk(r*scale,null,alpha(color,.12+.32*(1-fraction)),i===0?1.35:.85);
    g.restore();
  }
  {
    const n=angular?48:120;
    for(let j=0;j<n;j++) {
      const a=TAU*j/n;
      const rad=angular ? r*1.465/Math.max(Math.abs(Math.cos(a)),Math.abs(Math.sin(a)),.615*(Math.abs(Math.cos(a))+Math.abs(Math.sin(a)))) : r*1.51;
      const end=rad-(j%5===0?.068:.028)*r;
      g.lineWidth=angular?2.8:1.2;
      g.strokeStyle=alpha(color,j%5===0?.63:.26);
      g.beginPath();g.moveTo(rad*Math.cos(a),rad*Math.sin(a));g.lineTo(end*Math.cos(a),end*Math.sin(a));g.stroke();
    }
  }
  const metal=gradient(-r,-r,r,r,['#ffffff',color,alpha(color,.16),'#12242b',color,'#f3ffff']);
  disk(r,'#080f14',metal,2);
  g.shadowColor=color;g.shadowBlur=shine*32*dpr;
  disk(r*.94,null,color,r*.032);
  g.shadowBlur=0;
  const glass=gradient(0,-r,0,r,[alpha(color,.52),alpha(color,.19),alpha(color,.055),alpha(color,.1),alpha(color,.39)]);
  disk(r*.91,glass,alpha(color,.48),1);
  disk(r*.79,null,alpha(color,.14));
  g.scale(r/100,r/100);
  g.fillStyle=color;g.strokeStyle=color;
  g.lineWidth=6;g.lineCap='round';g.lineJoin='round';
  if(listening) {
    for(let i=-3;i<=3;i++) {
      const line=(14+23*Math.cos(i*.67))*(.58+.94*level*Math.abs(Math.sin(i+time*5)));
      g.beginPath();g.moveTo(i*12,-line);g.lineTo(i*12,line);g.stroke();
    }
  } else if(speaking) {
    g.beginPath();g.roundRect(-26,-26,52,52,8);g.fill();
  } else {
    g.beginPath();g.roundRect(-18,-43,36,58,angular?7:18);g.fill();
    g.beginPath();g.moveTo(-31,-9);g.lineTo(-31,-2);
    g.arc(0,-2,31,Math.PI,0,true);g.lineTo(31,-9);
    g.moveTo(0,29);g.lineTo(0,44);g.moveTo(-13,44);g.lineTo(13,44);g.stroke();
    if(state===3) {
      g.translate(68,66);disk(29,'#1a242e',color,2);
      g.rotate(-.7);g.lineWidth=4;
      for(const x of [-17,1]){g.beginPath();g.roundRect(x,-7,16,14,6);g.stroke()}
      g.beginPath();g.moveTo(-6,0);g.lineTo(6,0);g.stroke();
    }
  }
  g.restore();
}

function createDial(button, ratio=1) {
  const canvas=button.querySelector('canvas');
  let frame, state=0, amplitude=0;
  function draw(now=0) {
    cancelAnimationFrame(frame);
    if (!button.offsetWidth) return;
    const target=+document.getElementById('rms').value/100;
    amplitude=motion.matches ? target : amplitude*.45+target*.55;
    const moving=!motion.matches && (state===1 || state===2 || current().theme===2 && state===0);
    paintDial(canvas, current(), state, amplitude, moving?now/1000:0, ratio);
    if(moving) frame=requestAnimationFrame(draw);
  }
  const observer=new ResizeObserver(()=>draw(performance.now()));
  observer.observe(canvas);
  motion.addEventListener('change',()=>draw(performance.now()));
  return next=>{
    if(state!==next) amplitude=0;
    state=next;
    draw(performance.now());
  };
}