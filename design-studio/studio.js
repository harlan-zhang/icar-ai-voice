'use strict';
const $=selector=>document.querySelector(selector);
const $$=selector=>[...document.querySelectorAll(selector)];
const glyphs={
  mic:'M9 5a3 3 0 0 1 6 0v7a3 3 0 0 1-6 0zM5 10v2a7 7 0 0 0 14 0v-2M12 19v3M9 22h6',
  logo:'M12 2 22 8 12 14 2 8ZM2 12l10 6 10-6M2 16l10 6 10-6',
  car:'M3 16v-4l3-7h12l3 7v4M3 11h18v7H3zM6 15h2m8 0h2M5 18v2m14-2v2',
  image:'M3 4h18v16H3zM3 17l5-5 4 4 4-5 5 5M10 9a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0',
  screen:'M2 4h20v14H2zM8 21h8',undo:'M4 10a8 8 0 1 1 1 7M4 4v6h6',
  wave:'M3 10v4m4-8v12m5-16v20m5-15v10m4-7v4',
  audio:'M3 9h4l5-4v14l-5-4H3zM16 9q3 3 0 6m3-9q6 6 0 12',
  link:'M9 15l6-6m-4-3 2-2a5 5 0 0 1 7 7l-2 2m-5 5-2 2a5 5 0 0 1-7-7l2-2',
  copy:'M8 8h13v13H8zM15 5V3H3v12h2',code:'M7 7l-5 5 5 5m10-10 5 5-5 5M14 4l-4 16',
  expand:'M4 9V4h5M15 4h5v5m0 6v5h-5M9 20H4v-5',
  download:'M12 3v12m-5-5 5 5 5-5M3 16v5h18v-5',close:'M5 5l14 14M5 19 19 5',
  check:'M4 12l5 5L20 6',rain:'M5 15a5 5 0 0 1 1-10 7 7 0 0 1 13 3 4 4 0 0 1 0 7M9 13l-2 5m6-3-2 6m6-8-2 5',
  warm:'M5 19Q1 15 6 11T7 3M11 21Q7 17 12 13T13 5M17 19Q13 15 18 11T19 3',
  air:'M2 8h11a3 3 0 1 0-3-3M2 12h17a3 3 0 1 0-3-3M3 16h10a3 3 0 1 1-3 3',
  play:'M7 4v16l13-8z',send:'M3 4l18 8-18 8 2-8zM5 12h10',up:'M6 15l6-6 6 6',down:'M6 9l6 6 6-6'
};
function icon(name) {
  return '<svg class="glyph" aria-hidden="true" viewBox="0 0 24 24"><path d="'+glyphs[name]+'"/></svg>';
}
$$('[data-icon]').forEach(el=>el.insertAdjacentHTML('afterbegin',icon(el.dataset.icon)));
function buttons(container, labels, select) {
  container.innerHTML=labels.map((label,i)=>'<button data-index="'+i+'">'+label+'</button>').join('');
  container.onclick=e=>{
    const button=e.target.closest('button');
    if(button) select(+button.dataset.index);
  };
}
function mark(container,index) {
  [...container.children].forEach((el,i)=>el.setAttribute('aria-pressed',i===index));
}
let toast;
function notify(message) {
  clearTimeout(toast);
  $('#notice').textContent=message;
  toast=setTimeout(()=>$('#notice').textContent='',2600);
}
async function copy(text,label) {
  try {
    await navigator.clipboard.writeText(text);
    if($('#source').open) $('#source .primary').textContent='已复制';
    else notify(label+' 已复制');
  } catch(error) {
    console.warn('剪贴板不可用',error);
    window.prompt('浏览器限制了剪贴板，请全选复制',text);
  }
}

const designs=[
  {name:'极光薄荷',line:'精密座舱',mint:'#70EACC',rose:'#FF9691',amber:'#FFC77B',canvas:'#0D141B',panel:'#19242F',
   size:188,glow:56,rings:3,path:'M1 21V13L9 5Q12 2 15 5L18 8L14 12L12 10ZM2 24L22 4L26 8L6 28ZM12 27L16 23L18 25L31 12V20L21 30Q18 33 15 30Z',
   concept:'两道折返的声轨夹住一道斜切光束。圆盘刻度和连续波纹延续相同的节奏。'},
  {name:'黑曜琥珀金',line:'硬派旗舰',mint:'#FFB65F',rose:'#FF8672',amber:'#FFDA89',canvas:'#181716',panel:'#282522',
   size:194,glow:43,rings:2,path:'M2 9L8 3H24L30 9V16H24V11L22 9H10L8 11V16H2ZM2 19H8V22L11 25H21L24 22V19H30V24L23 31H9L2 24ZM13 12H19V22H13Z',
   concept:'取自方盒子车身的切角轮廓。上下断开的护框围住实体按键，呼应分段电平条。'},
  {name:'冰川流光',line:'未来座舱 · 液态玻璃',mint:'#6BE6FA',rose:'#E19BF8',amber:'#FFCA89',canvas:'#0B1220',panel:'#192839',
   size:206,glow:70,rings:4,path:'M1 16C1 8 7 2 16 2C24 2 30 8 31 15Q31 18 27 18H25V16H27Q29 16 29 15C28 9 23 4 16 4C9 4 4 9 3 15ZM31 19C30 27 24 32 16 32C8 32 2 27 1 20Q1 18 4 17L11 14Q13 13 12 16L10 21Q11 22 14 18L15 19Q11 25 8 23Q6 22 9 17L5 19Q3 20 4 22C6 27 10 30 16 30C23 30 28 25 29 20ZM8 11A1.8 1.8 0 1 0 11.6 11A1.8 1.8 0 1 0 8 11ZM14 15A1 1 0 0 1 16 15V17A1 1 0 0 1 14 17ZM17.5 11A1 1 0 0 1 19.5 11V23A1 1 0 0 1 17.5 23ZM21 13A1 1 0 0 1 23 13V21A1 1 0 0 1 21 21ZM24.5 15A1 1 0 0 1 26.5 15V19A1 1 0 0 1 24.5 19Z',
   concept:'手写 i 的起笔接入环形声轨，右侧声波从短到长再收拢。冰川青渐变与悬浮球的边缘高光相呼应。'}
].map((design,theme)=>({...design,theme,muted:'#BBC9D5'}));
let selected=2;
const prefs=designs.map(d=>({...d}));
const current=()=>prefs[selected];
const letter=i=>'ABC'[i];
buttons($('#themes'), designs.map((d,i)=>
  '<canvas aria-hidden="true"></canvas><span class="letter">'+letter(i)+'</span><span class="chosen">'+icon('check')+'</span>'+
  '<span class="theme-name">'+d.name+'<small>'+d.line+'</small></span>'), selectTheme);
$$('#themes canvas').forEach(landscape);

const prompts=['点按说话','正在聆听…','小智播报中','未绑定小智'];
let state=0;
const dial=createDial($('#designer-dial'));
buttons($('#states'),['待机','聆听中','播报中','未绑定'].map((s,i)=>icon(['mic','wave','audio','link'][i])+s),setState);
function setState(index) {
  state=index;
  mark($('#states'),index);
  $('#prompt').textContent=prompts[index];
  $('#designer-dial').setAttribute('aria-label',['点按说话','模拟播报','停止播报','模拟绑定'][state]);
  dial(state);
}
$('#designer-dial').onclick=()=>setState([1,2,0,0][state]);
const settings=[
  ['size','按钮直径',128,MAX_DIAMETER,'px'],
  ['glow','光晕强度',0,100,'%'],
  ['rings','环带数量',1,5,' 层']
];
$('#sliders').innerHTML=settings.map(([id,name,min,max])=>
  '<label>'+name+'<output for="'+id+'"></output><input id="'+id+'" type="range" min="'+min+'" max="'+max+'"></label>').join('');
function displayRange(el,unit) {
  $('output[for="'+el.id+'"]').textContent=el.value+unit;
  el.style.setProperty('--pct',(el.value-el.min)/(el.max-el.min)*100+'%');
}
function displayRms() {
  displayRange($('#rms'),'%');
}
$('#rms').oninput=()=>{displayRms();setState(1)};
displayRms();
const inkKeys=['canvas','panel','mint','rose','amber','muted'];
function kotlin() {
  const d=current();
  const ink=inkKeys.map(k=>'    val '+k+' = android.graphics.Color.parseColor("'+d[k]+'")').join('\n');
  return '// '+letter(selected)+' · '+d.name+'  /  UiKit.kt 中的 Ink 配色节选\n'+
    'internal object StudioInk {\n'+ink+'\n}\n\n'+
    '// VoiceDial.kt 设计参考，按实际可用空间缩放\ninternal object DialSpec {\n'+
    '    const val diameterPx = '+d.size+'f\n    const val haloAlpha = '+Math.round(255*d.glow/100)+
    '\n    const val ringCount = '+d.rings+'\n    const val ringSpread = 0.38f\n'+
    '    fun amplitude(last: Float, rms: Float) =\n        last * 0.45f + (rms * 4.2f).coerceIn(0f, 1f) * 0.55f\n}';
}
function updateParameters() {
  const d=current();
  document.body.dataset.theme=letter(selected);
  const root=document.documentElement.style;
  root.setProperty('--accent',designs[selected].mint);
  for(const k of inkKeys) root.setProperty('--'+k,d[k]);
  $('#tone').value=d.mint;
  $('output[for="tone"]').textContent=d.mint;
  settings.forEach(([key,,,,unit])=>{const el=$('#'+key);el.value=d[key];displayRange(el,unit)});
  $('#ink').innerHTML=inkKeys.map(k=>'<div><i style="background:'+d[k]+'"></i>Ink.'+k+'<code>'+d[k]+'</code></div>').join('');
  setState(state);
  renderLogo();
}
$('#sliders').oninput=e=>{current()[e.target.id]=+e.target.value;updateParameters()};
$('#tone').oninput=e=>{current().mint=e.target.value.toUpperCase();updateParameters()};
$('#reset').onclick=()=>{prefs[selected]={...designs[selected]};updateParameters();notify('已恢复本方案的外观参数')};
$('#copy-kt').onclick=$('#source .primary').onclick=()=>copy(kotlin(),'Kotlin 参数');
$('#details').onclick=()=>{$('#source .primary').innerHTML=icon('copy')+'复制代码';$('#source pre').textContent=kotlin();$('#source').showModal()};
$('#source .square').onclick=()=>$('#source').close();

// SVG and VectorDrawable consume identical filled paths and transforms.
const variants=['桌面图标','导航徽章','启动标志'], sizes=[48,72,128,192];
let variant=0, light=0, dimension=2;
function logoParts(v, bright) {
  const d=current();
  const background='M24 0H76Q100 0 100 24V76Q100 100 76 100H24Q0 100 0 76V24Q0 0 24 0Z';
  const scale=[1.92,2.82,1.74][v];
  const color=v===0 && selected===2 ? "#F4FDFF" : v===0 ? d.canvas : bright ? d.canvas : d.mint;
  const parts=v===0 ? [{path:background,fill:d.mint,gradient:selected===2}] : [];
  if(v===2) {
    const frame=[
      'M4 49A46 46 0 0 1 85 20L82 23A42 42 0 0 0 8 49ZM96 51A46 46 0 0 1 15 80L18 77A42 42 0 0 0 92 51Z',
      'M4 38V22L22 4H78L96 22V38H91V24L76 9H24L9 24V38ZM4 62V78L22 96H78L96 78V62H91V76L76 91H24L9 76V62Z',
      'M4 51Q40 -16 96 19Q42 -5 4 51ZM96 49Q60 116 4 81Q58 105 96 49Z'
    ];
    parts.push({path:frame[selected],fill:color});
  }
  return [...parts,{path:d.path,fill:color,scale,x:50-scale*16,y:50-scale*17}];
}
function vector(v=variant, size=sizes[dimension], bright=light, xml=false) {
  const id='ice-'+size+'-'+bright;
  const end='#365FE9';
  const paths=logoParts(v,bright).map(({path,fill,scale,x,y,gradient})=>{
    if(gradient) {
      if(xml) return '<path android:pathData="'+path+'"><aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="15" android:startY="0" android:endX="85" android:endY="100" android:startColor="'+fill+'" android:endColor="'+end+'"/></aapt:attr></path>';
      return '<defs><linearGradient id="'+id+'" x1="15%" y1="0%" x2="85%" y2="100%"><stop stop-color="'+fill+'"/><stop offset="1" stop-color="'+end+'"/></linearGradient></defs><path fill="url(#'+id+')" d="'+path+'"/>';
    }
    if(!xml) return '<path fill="'+fill+'" '+(scale?'transform="translate('+x+' '+y+') scale('+scale+')" ':'')+'d="'+path+'"/>';
    const p='<path android:fillColor="'+fill+'" android:pathData="'+path+'"/>';
    return scale ? '<group android:translateX="'+x+'" android:translateY="'+y+'" android:scaleX="'+scale+'" android:scaleY="'+scale+'">'+p+'</group>' : p;
  }).join('\n');
  if(xml) return '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:aapt="http://schemas.android.com/aapt" xmlns:android="http://schemas.android.com/apk/res/android" android:width="'+size+'dp" android:height="'+size+'dp" android:viewportWidth="100" android:viewportHeight="100">\n'+paths+'\n</vector>';
  return '<svg xmlns="http://www.w3.org/2000/svg" width="'+size+'" height="'+size+'" viewBox="0 0 100 100">\n'+paths+'\n</svg>';
}
buttons($('#grounds'),['深色','浅色'],i=>{light=i;renderLogo()});
buttons($('#sizes'),sizes.map(s=>s+'px'),i=>{dimension=i;renderLogo()});
function renderLogo() {
  mark($('#grounds'),light);
  mark($('#sizes'),dimension);
  const d=current();
  $('#logo .stage').classList.toggle('light',!!light);
  $('#proof').innerHTML='<div>'+vector()+'</div><strong>'+(variant===1?'小智语音':'iCAR 小智语音')+'</strong>';
  $('#proof').dataset.variant=variant;
  $('#rationale').textContent=d.concept;
  buttons($('#variants'),variants.map((v,i)=>vector(i,38,false)+v+icon('check')),i=>{
    variant=i;renderLogo();$('#variants').children[i].focus({preventScroll:true});
  });
  mark($('#variants'),variant);
}
$$('[data-export]').forEach(el=>el.onclick=()=>{
  const type=el.dataset.export;
  if(type==='copy') return copy(vector(),'SVG');
  const xml=type==='xml';
  const url=URL.createObjectURL(new Blob([vector(variant,sizes[dimension],light,xml)],{type:xml?'application/xml':'image/svg+xml'}));
  const anchor=document.createElement('a');
  anchor.href=url;
  anchor.download='ic_xiaozhi_'+letter(selected).toLowerCase()+'_'+['app','badge','splash'][variant]+'_'+sizes[dimension]+'.'+type;
  anchor.click();
  setTimeout(()=>URL.revokeObjectURL(url),5000);
});

function selectTheme(i) {
  selected=i;
  mark($('#themes'),i);
  updateParameters();
  if(!$('#car').hidden) renderCar();
}
function enlarge(el) {
  const active=el.classList.toggle('enlarged');
  document.body.classList.toggle('locked',active);
  if(el.id==='car') scaleScreen();
  const toggle=el.querySelector('[data-enlarge]');
  toggle.innerHTML=icon(active?'close':'expand');
  toggle.setAttribute('aria-label',active?'退出放大':'放大预览');
  for(const node of [document.querySelector('header'),$('#directions'),$('footer')]) node.inert=active;
  $('#mic .inspector').inert=active;
}
$$('[data-enlarge]').forEach(btn=>btn.onclick=()=>enlarge($('#'+btn.dataset.enlarge)));
document.addEventListener('keydown',event=>{
  if(event.key==='Escape' && $('.enlarged')) enlarge($('.enlarged'));
});
function route() {
  const active=$$('nav a').find(a=>a.hash===location.hash) || $('nav a');
  if($('.enlarged')) enlarge($('.enlarged'));
  $$('nav a').forEach(a=>{
    a.toggleAttribute('aria-current',a===active);
    $(a.hash).hidden=a!==active;
  });
  $('#directions').hidden=active.hash==='#gallery';
  if(active.hash==='#car') renderCar();
  else stopCar();
  if(active.hash==='#gallery') renderGallery();
  else pauseGallery();
  window.scrollTo(0,0);
}
window.addEventListener('hashchange',route);
window.addEventListener('DOMContentLoaded',()=>{selectTheme(selected);route()});