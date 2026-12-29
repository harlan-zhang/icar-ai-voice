'use strict';
const galleries=['Logo 与麦克风','首页与快捷操作'];
const viewer=$('#viewer');
let category=0,poll,viewing;
const plates=$('#plates');
buttons($('#categories'),galleries,i=>{category=i;renderGallery()});
function loadPlate(slot,i,attempt=0) {
  const photo=new Image();
  photo.alt=letter(i)+' · '+designs[i].name+' · '+galleries[category];
  photo.onload=()=>{
    const btn=document.createElement('button');
    btn.className='preview';
    btn.append(photo);
    btn.insertAdjacentHTML('beforeend',icon('expand'));
    btn.onclick=()=>view(i);
    slot.replaceChildren(btn);
    reportPlates();
  };
  photo.onerror=()=>{
    slot.innerHTML='<div class="waiting">'+icon('image')+'等待概念稿就绪<button>'+icon('undo')+'刷新</button></div>';
    slot.querySelector('button').onclick=()=>loadPlate(slot,i,attempt+1);
    reportPlates();
  };
  photo.src='concepts/concept-'+letter(i).toLowerCase()+'-'+['brand-mic','screens'][category]+'.png'+(attempt?'?v='+Date.now():'');
}
function reportPlates() {
  const count=$$('#plates img').length;
  $('#progress').textContent=count===3?'点按图片放大，使用左右方向键切换方案。':'已载入 '+count+' / 3 张。缺失的图片每 8 秒自动刷新。';
  if(count===3) pauseGallery();
  if(viewer.open) updateCompare();
}
function pauseGallery(){clearInterval(poll)}
function renderGallery() {
  pauseGallery();
  mark($('#categories'),category);
  plates.innerHTML=designs.map((d,i)=>'<article class="plate"><div class="slot"></div><div class="bar"><h2>'+letter(i)+' · '+d.name+'</h2><span>'+d.line+'</span><button>体验方案</button></div></article>').join('');
  $$('.plate .bar button').forEach((btn,i)=>btn.onclick=()=>{
    selectTheme(i);location.hash=category?'car':'mic';
  });
  $$('.slot').forEach((slot,i)=>loadPlate(slot,i));
  poll=setInterval(()=>$$('.slot').forEach((slot,i)=>{
    if(slot.querySelector('.waiting')) loadPlate(slot,i,1);
  }),8000);
  reportPlates();
}
function updateCompare() {
  buttons($('#compare'),designs.map((d,i)=>letter(i)+' · '+d.name),view);
  $$('#compare button').forEach((btn,i)=>btn.disabled=!plates.children[i].querySelector('img'));
  mark($('#compare'),viewing);
}
function zoom(native) {
  $('#picture').classList.toggle('native',native);
  $('#zoom').textContent=native?'适应屏幕':'原图';
}
function view(i) {
  const img=plates.children[i].querySelector('img');
  if(!img) return;
  viewing=i;
  $('#viewer h2').textContent=img.alt;
  $('#picture').replaceChildren(img.cloneNode());
  zoom(false);updateCompare();
  if(!viewer.open) viewer.showModal();
}
$('#picture').onclick=$('#zoom').onclick=()=>zoom(!$('#picture').classList.contains('native'));
$('#viewer .square').onclick=()=>viewer.close();
viewer.onkeydown=e=>{
  if(!['ArrowLeft','ArrowRight'].includes(e.key))return;
  e.preventDefault();
  for(let offset=1;offset<=2;offset++) {
    const index=(viewing+3+offset*(e.key==='ArrowRight'?1:-1))%3;
    if(plates.children[index].querySelector('img')) return view(index);
  }
};