'use strict';
const scenes=[
  {name:'下雨模式',icon:'rain',trigger:'下雨了',steps:['前雨刮调至自动','开启后雨刮','开启后视镜加热','开启前挡除霜','开启后雾灯']},
  {name:'暖车模式',icon:'warm',trigger:'有点冷',steps:['全车温度调至 26°C','空调风量调至 3 档']},
  {name:'快速透气',icon:'air',trigger:'透透气',steps:['全车车窗打开透气缝','空调风量调至 4 档']},
  {name:'一键备车',icon:'car',trigger:'准备出发',steps:['开启空调','全车温度调至 23°C','空调风量调至 2 档']}
];
const screenRoot=$('#screen');
screenRoot.innerHTML=`
  <div class="car-top"><span class="car-logo"></span>iCAR 小智语音<time></time></div>
  <div class="car-nav"></div>
  <div id="home">
    <div class="talk">
      <button class="dial" id="car-dial"><canvas></canvas></button>
      <strong id="talk-title"></strong>
    </div>
    <div class="history panel">
      <h3>语音对话</h3>
      <div id="dialogue" aria-live="polite"><span></span><p></p><div id="results"></div></div>
      <form id="composer">
        <input aria-label="文字指令" placeholder="输入文字指令" maxlength="64" required>
        <button aria-label="发送指令">${icon('send')}</button>
      </form>
    </div>
    <div id="strip"></div>
  </div>
  <div id="shortcuts" hidden>
    <div id="scene-list"></div>
    <div class="panel detail">
      <h3></h3><p></p>
      <ol id="sequence"></ol>
      <div class="actions"><button id="modify"></button><button id="execute"></button></div>
    </div>
  </div>`;
const carDial=createDial($('#car-dial'),1.13);
const talkButton=$('#car-dial');
const controls=$('.car-nav');
let page=0,scene=0,talkState=0,edit=null,job,done=0,voiceTimer;
let lastRequest='打开下雨模式',lastReply='已开启下雨模式。',results=[...scenes[0].steps];
buttons(controls,[icon('mic')+'首页',icon('logo')+'快捷组合'],i=>{
  page=i;edit=null;renderCar();
});
function scaleScreen() {
  const width=$('#display').getBoundingClientRect().width;
  if(width) screenRoot.style.transform='scale('+width/1230+')';
}
new ResizeObserver(scaleScreen).observe($('#display'));
function showMessage() {
  $('#dialogue span').textContent=lastRequest;
  $('#dialogue p').textContent=lastReply;
  const tags=$('#results');
  tags.replaceChildren(...results.map(step=>{
    const tag=document.createElement('small');tag.textContent='✓ '+step;return tag;
  }));
}
function talk(next) {
  clearTimeout(voiceTimer);
  talkState=next;
  talkButton.setAttribute('aria-label',next===0?prompts[0]:next===1?'结束聆听':'停止播报');
  $('#talk-title').textContent=prompts[next];
  carDial(next);
  if(next===2) voiceTimer=setTimeout(()=>talk(0),2400);
}
function describeScene() {
  const item=scenes[scene],steps=edit || item.steps;
  mark($('#scene-list'),scene);
  $('.detail h3').innerHTML=icon(item.icon)+item.name;
  $('.detail p').textContent=edit?'用上下箭头调整执行顺序':job?'正在执行第 '+(done+1)+' 项动作':done===steps.length?'已完成 '+done+' 项动作':'说「'+item.trigger+'」或点按执行';
  $('#sequence').innerHTML=steps.map((step,i)=>
    '<li class="'+(i<done?'complete':job && i===done?'running':'')+'"><span>'+(i<done?'✓':i+1)+'</span>'+step+
    (edit?'<button data-move="-1" aria-label="上移'+step+'" '+(!i?'disabled':'')+'>'+icon('up')+'</button><button data-move="1" aria-label="下移'+step+'" '+(i===steps.length-1?'disabled':'')+'>'+icon('down')+'</button>':'')+'</li>').join('');
  $('#modify').textContent=edit?'取消':'编辑顺序';
  $('#modify').disabled=!!job;
  $('#execute').textContent=edit?'保存顺序':job?'执行中…':'一键执行';
  $('#execute').disabled=!!job;
  $$('#scene-list button,#strip button,#composer button,#composer input,#car-dial').forEach(el=>el.disabled=!!job);
}
function renderCar() {
  $('.car-logo').innerHTML=vector(1,50,false);
  $('#screen time').textContent=new Date().toTimeString().slice(0,5);
  mark(controls,page);
  $('#home').hidden=page!==0;
  $('#shortcuts').hidden=page!==1;
  const labels=scenes.map(item=>icon(item.icon)+'<span>'+item.name+'<small>'+item.steps.length+' 项动作</small></span>');
  buttons($('#strip'),labels,i=>runScene(i));
  buttons($('#scene-list'),labels,i=>{scene=i;done=0;edit=null;describeScene()});
  if(page && talkState===1) talk(0);
  showMessage();describeScene();scaleScreen();carDial(talkState);
}
function runScene(index,request=scenes[index].name) {
  if(job) return;
  talk(0);scene=index;done=0;edit=null;
  const item=scenes[scene];
  lastRequest=request;
  function advance() {
    const completed=done===item.steps.length;
    results=item.steps.slice(0,done);
    lastReply=completed?'已完成'+item.name+'。':'正在执行 · '+item.steps[done];
    job=completed?undefined:setTimeout(()=>{done++;advance()},560);
    showMessage();describeScene();
    if(completed && !page) talk(2);
  }
  advance();
}
talkButton.onclick=()=>{
  if(talkState===2) return talk(0);
  if(talkState===1) return runScene(scene,'打开'+scenes[scene].name);
  talk(1);
  voiceTimer=setTimeout(()=>runScene(scene,'打开'+scenes[scene].name),2900);
};
$('#composer').onsubmit=event=>{
  event.preventDefault();
  const input=$('#composer input'),text=input.value.trim();
  if(!text || job) return;
  input.value='';
  const i=scenes.findIndex(s=>text.includes(s.name)||text.includes(s.trigger));
  if(i>=0) return runScene(i,text);
  talk(0);lastRequest=text;lastReply='此原型可模拟四个快捷组合。试试「透透气」。';results=[];showMessage();
};
$('#modify').onclick=()=>{edit=edit?null:[...scenes[scene].steps];done=0;describeScene()};
$('#sequence').onclick=event=>{
  const btn=event.target.closest('[data-move]');
  if(!btn || !edit) return;
  const i=[...$('#sequence').children].indexOf(btn.parentElement);
  const j=i+Number(btn.dataset.move);
  [edit[i],edit[j]]=[edit[j],edit[i]];
  describeScene();
};
$('#execute').onclick=()=>{
  if(!edit) return runScene(scene);
  scenes[scene].steps=edit;edit=null;describeScene();
};
function stopCar() {
  clearTimeout(job);
  if(job) {lastReply='模拟已停止。';done=0}
  job=undefined;talk(0);
}
talk(0);