const assert=require('node:assert/strict');
const fs=require('node:fs'),vm=require('node:vm'),test=require('node:test');
const source=name=>fs.readFileSync('frontend/assets/js/'+name,'utf8');
function api(fetch){const window={Auth:{token:()=> 'test',currentUser:()=>({id:'alice'})}};vm.runInNewContext(source('api.js'),{window,fetch,AbortController,setTimeout,clearTimeout});return window.API;}
function response(data){return {ok:true,status:200,json:()=>Promise.resolve({code:0,data})};}
test('feed fetches every page before returning authoritative history',async()=>{
 const calls=[];const client=api(url=>{calls.push(url);return Promise.resolve(response({items:Array.from({length:calls.length===1?20:5},(_,i)=>({video_id:'v'+((calls.length-1)*20+i)})),has_more:calls.length===1}));});
 const items=await client.feed();assert.equal(items.length,25);assert.equal(calls.length,2);assert.match(calls[1],/page=2/);
});
test('a later page failure rejects instead of returning a partial destructive snapshot',async()=>{
 let calls=0;const client=api(()=>++calls===1?Promise.resolve(response({items:[{video_id:'a'}],has_more:true})):Promise.reject(new Error('offline')));
 await assert.rejects(client.feed(),/offline/);
});
test('anonymous video reads use the public library endpoint',async()=>{
 let url;const window={};vm.runInNewContext(source('api.js'),{window,fetch:(u)=>{url=u;return Promise.resolve(response({video_id:'a'}));},setTimeout,clearTimeout,AbortController});
 await window.API.getVideo('a');assert.equal(url,'/api/v1/videos/library/a');
});
test('task recovery survives page departure and ignores an old account response',async()=>{
 let user={id:'alice'},resolve,pushed=[];const timers=new Map();let seq=0;
 const window={Auth:{currentUser:()=>user},API:{tasks:()=>new Promise(r=>resolve=r)},MOCK:{pushGenerated:a=>pushed.push(a),setTaskSnapshot() {}}};
 vm.runInNewContext(source('tasks.js'),{window,document:{hidden:false,addEventListener(){}},setTimeout:fn=>{timers.set(++seq,fn);return seq;},clearTimeout:id=>timers.delete(id)});
 const first=window.Tasks.refresh();resolve([{task_id:'one',status:'processing'}]);await first;
 assert.equal(window.Tasks.snapshot()[0].task_id,'one');assert.equal(timers.size,1);
 const pending=window.Tasks.refresh();window.Tasks.reset();user={id:'bob'};resolve([{task_id:'old',status:'succeeded',asset:{video_id:'private-alice'}}]);await pending;
 assert.equal(window.Tasks.snapshot().length,0);assert.equal(pushed.length,0);assert.equal(timers.size,0);
});
test('starfield destroy removes listeners and cannot resume after visibility change',()=>{
 const winEvents=new Map(),docEvents=new Map();let rafCount=0;
 const ctx=new Proxy({createImageData:(w,h)=>({data:new Uint8ClampedArray(w*h*4)}),createLinearGradient:()=>({addColorStop(){}}),createRadialGradient:()=>({addColorStop(){}})},{get:(o,k)=>o[k]||(()=>{})});
 const canvas=()=>({style:{},clientWidth:16,clientHeight:16,getBoundingClientRect:()=>({width:16,height:16}),getContext:()=>ctx});
 const window={devicePixelRatio:1,innerWidth:16,innerHeight:16,matchMedia:()=>({matches:false}),addEventListener:(n,f)=>winEvents.set(n,f),removeEventListener:(n,f)=>{if(winEvents.get(n)===f)winEvents.delete(n);}};
 const document={hidden:false,createElement:canvas,addEventListener:(n,f)=>docEvents.set(n,f),removeEventListener:(n,f)=>{if(docEvents.get(n)===f)docEvents.delete(n);}};
 vm.runInNewContext(source('starfield.js'),{window,document,requestAnimationFrame:()=>++rafCount,cancelAnimationFrame(){},setTimeout,clearTimeout});
 const star=window.Starfield.mount(canvas()),listener=docEvents.get('visibilitychange');star.destroy();const count=rafCount;listener();star.start();assert.equal(rafCount,count);assert.equal(winEvents.size,0);assert.equal(docEvents.size,0);
});

test('an initially empty home displays a loaded library smaller than one page',()=>{
 class N {constructor(){this.children=[];this.listeners={};} set innerHTML(v){this.children=[];}appendChild(n){this.children.push(n);n.parentNode=this;}removeChild(n){this.children=this.children.filter(x=>x!==n);}addEventListener(k,f){this.listeners[k]=f;}}
 const window={UI:{el:()=>new N(),buildCard:()=>new N()},MOCK:{},API:{}};
 vm.runInNewContext(source('pages.js').replace('  window.Pages.home = function','  window.testPaginate = paginate;\n  window.Pages.home = function'),{window});
 const parent=new N(),host=new N();parent.appendChild(host);let items=[];
 const pager=window.testPaginate(host,()=>items,{step:9});pager.render();assert.equal(host.children.length,0);
 items=Array.from({length:8},(_,i)=>({video_id:String(i)}));pager.render();assert.equal(host.children.length,8);
});
