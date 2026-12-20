// Optional integration smoke test. Uses existing Playwright/JDK, ephemeral H2 and no provider keys.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),crypto=require('node:crypto');
const {spawn,spawnSync}=require('node:child_process');const assert=require('node:assert/strict');
const root=path.resolve(__dirname,'../..');
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright');
const java=process.env.SLOWSCAPE_TEST_JAVA||'java';
async function freePort(){const server=net.createServer();await new Promise(r=>server.listen(0,'127.0.0.1',r));const port=server.address().port;await new Promise(r=>server.close(r));return port;}
(async()=>{
 const report=fs.readFileSync(path.join(root,'backend/target/surefire-reports/TEST-com.slowscape.config.SecurityConfigTest.xml'),'utf8');
 const cp=report.match(/name="java.class.path" value="([^"]+)"/)[1].replace(/&amp;/g,'&');
 const port=await freePort(),base='http://127.0.0.1:'+port,artifacts=path.join(root,'backend/target/browser-smoke');fs.mkdirSync(artifacts,{recursive:true});
 const env={...process.env,JWT_TOKEN_SECRET:crypto.randomBytes(32).toString('hex'),SLOWSCAPE_PRODUCTION:'false',ADMIN_PASSWORD:'',HAPPYHORSE_API_KEY:'',WAN_API_KEY:'',HAILUO_API_KEY:'',KLING_API_KEY:''};
 const child=spawn(java,['-cp',cp,'com.slowscape.SlowScapeApplication','--server.address=127.0.0.1','--server.port='+port,
 '--spring.datasource.url=jdbc:h2:mem:browser_smoke;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1',
 '--spring.datasource.driver-class-name=org.h2.Driver','--spring.datasource.username=sa','--spring.datasource.password=',
 '--slowscape.mock.enabled=true','--slowscape.media.enabled=false','--slowscape.happyhorse.api-key=','--slowscape.wan.api-key=','--slowscape.hailuo.api-key=','--slowscape.kling.api-key='],{cwd:path.join(root,'backend'),env,windowsHide:true});
 const log=fs.createWriteStream(path.join(artifacts,'server.log'));child.stdout.pipe(log);child.stderr.pipe(log);
 let browser;
 try{
  const deadline=Date.now()+45000;let ready=false;
  while(Date.now()<deadline){if(child.exitCode!==null)throw Error('Test server exited: '+child.exitCode);try{ready=(await fetch(base+'/actuator/health')).ok;}catch{}if(ready)break;await new Promise(r=>setTimeout(r,250));}
  assert.ok(ready,'ephemeral backend must become ready');
  browser=await chromium.launch({headless:true});const context=await browser.newContext({viewport:{width:1365,height:900}});const page=await context.newPage();
  const errors=[];page.on('console',message=>{if(message.type()==='error')console.error('BROWSER: '+message.text());});page.on('pageerror',e=>{errors.push(e.message);console.error('PAGE ERROR: '+e.message);});
  // Replace external media/fonts locally: no outgoing browser traffic in this smoke run.
  let fixture;
  if(process.env.SLOWSCAPE_TEST_FFMPEG){
   await page.setContent('<html><body style="margin:0;background:#426752;width:320px;height:180px"><h1 style="color:#def;padding:40px">SlowScape</h1></body></html>');
   const jpeg=await page.screenshot({type:'jpeg'});
   const encoded=spawnSync(process.env.SLOWSCAPE_TEST_FFMPEG,['-f','image2pipe','-vcodec','mjpeg','-framerate','5','-i','pipe:0','-c:v','libvpx','-f','webm','pipe:1'],{input:Buffer.concat(Array(25).fill(jpeg)),maxBuffer:10*1024*1024,windowsHide:true});
   if(encoded.status!==0)throw Error(encoded.stderr.toString());fixture=encoded.stdout;
  }
  await context.route('**/*',async route=>{const url=route.request().url();if(url.startsWith(base))return route.continue();if(url.endsWith('.mp4') && fixture)return route.fulfill({status:200,contentType:'video/webm',body:fixture});if(/\.jpg/.test(url))return route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="640" height="360"><rect width="640" height="360" fill="#496858"/></svg>'});return route.abort();});
  await page.goto(base);console.log('Loaded title: '+await page.title());await page.locator('.card').first().waitFor({timeout:8000}).catch(async error=>{await page.screenshot({path:path.join(artifacts,'failure.png'),fullPage:true});console.error(await page.locator('body').innerText());console.error('Library API:',await (await fetch(base+'/api/v1/videos/library')).text());throw error;});assert.equal(new URL(page.url()).hash,'#/');
  await page.locator('.card').first().click();await page.locator('.watch-mode-picker').waitFor();assert.equal(await page.locator('.watch-mode-picker').inputValue(),'0');
  await page.getByRole('button',{name:'耳语',exact:true}).click();assert.equal(await page.locator('.whisper').evaluate(n=>n.hidden),false);assert.equal(await page.locator('.wh-close').evaluate(n=>document.activeElement===n),true);
  await page.keyboard.press('Escape');assert.equal(await page.locator('.whisper').evaluate(n=>n.hidden),true);
  await page.locator('.watch-mode-picker').selectOption('30000');await page.getByRole('button',{name:'下一片风景'}).click();
  if(fixture){await page.waitForFunction(()=>{const videos=[...document.querySelectorAll('.roam-layer video')];return videos.some(v=>!v.paused);});assert.ok(await page.evaluate(()=>[...document.querySelectorAll('.roam-layer:not(.is-active) video')].every(v=>v.paused)));}
  await page.screenshot({path:path.join(artifacts,'desktop-watch.png')});
  if(fixture){
    await page.evaluate(()=>{const card=window.UI.buildCard({video_id:'frame-smoke',source:'happyhorse',title:'Frame check',preview:'https://assets.mixkit.co/videos/smoke.mp4',master:'https://assets.mixkit.co/videos/smoke.mp4'},false,0);document.body.appendChild(card);card.scrollIntoView();});
    await page.waitForFunction(()=>{const video=document.querySelector('.frame-poster');return video && video.readyState>=2 && video.paused;});
    await page.evaluate(()=>{const card=document.querySelector('[data-id="frame-smoke"]');card._releaseMedia();card.remove();});
  }
  for(let i=0;i<3;i++){await page.locator('.back').click();await page.locator('.card').first().click();await page.locator('.watch-mode-picker').waitFor();}
  await page.locator('.back').click();
  // New disposable accounts exist only in this in-memory test backend.
  async function register(name){const res=await fetch(base+'/api/v1/auth/register',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:name,email:name+'@example.test',password:'temporary-test-password'})});assert.equal(res.status,201);return (await res.json()).data;}
  const alice=await register('smoke-alice'),bob=await register('smoke-bob');
  await page.evaluate(data=>{localStorage.setItem('slowscape.token',data.token);localStorage.setItem('slowscape.user',JSON.stringify(data.user));},alice);await page.reload();
  await page.locator('.card').first().click();await page.getByRole('button',{name:'收藏风景'}).click();await page.waitForFunction(()=>document.querySelector('[aria-label="收藏风景"]').getAttribute('aria-pressed')==='true');
  await page.reload();await page.locator('.watch-mode-picker').waitFor();assert.equal(await page.getByRole('button',{name:'收藏风景'}).getAttribute('aria-pressed'),'true');
  await page.goto(base+'/#/generate');await page.getByLabel('描述你想看到的景色').fill('烟雾很轻的森林');
  const responsePromise=page.waitForResponse(r=>r.url().endsWith('/videos/generate') && r.request().method()==='POST');
  await page.getByRole('button',{name:'种下这片风景',exact:true}).click();const accepted=(await (await responsePromise).json()).data;
  await page.goto(base+'/#/mine');await page.getByRole('button',{name:'取消',exact:true}).first().waitFor();await page.getByRole('button',{name:'取消',exact:true}).first().click();await page.getByText('已取消',{exact:true}).waitFor();await page.reload();await page.getByText('已取消',{exact:true}).waitFor();
  await page.goto(base+'/#/generate');await page.getByLabel('描述你想看到的景色').fill('海岸线');await page.getByRole('button',{name:'种下这片风景',exact:true}).click();await page.goto(base+'/#/mine');await page.reload();await page.getByRole('button',{name:'保存名称',exact:true}).first().waitFor({timeout:15000});
  await page.getByLabel('作品名称').first().fill('我的安静海岸');await page.getByRole('button',{name:'保存名称',exact:true}).first().click();await page.getByLabel('作品名称').first().waitFor();
  const feedRes=await fetch(base+'/api/v1/videos/feed',{headers:{Authorization:'Bearer '+alice.token}});const assets=(await feedRes.json()).data.items;assert.equal(assets.length,1);assert.equal(assets[0].title,'我的安静海岸');
  const denied=await fetch(base+'/api/v1/videos/'+assets[0].video_id,{headers:{Authorization:'Bearer '+bob.token}});assert.equal(denied.status,404);
  await page.evaluate(()=>scrollTo(0,0));await page.waitForFunction(()=>[...document.querySelectorAll('.card')].every(c=>Number(getComputedStyle(c).opacity)>.99));await page.screenshot({path:path.join(artifacts,'desktop-mine.png'),fullPage:true});
  await page.getByRole('button',{name:'删除作品',exact:true}).first().click();await page.getByRole('button',{name:'确认删除视频及耳语',exact:true}).first().click();await page.getByText('作品已删除',{exact:false}).waitFor();
  const deleted=await fetch(base+'/api/v1/videos/feed',{headers:{Authorization:'Bearer '+alice.token}});assert.equal((await deleted.json()).data.items.length,0);
  const mobile=await browser.newContext({viewport:{width:390,height:844},isMobile:true,hasTouch:true});await mobile.route('**/*',route=>route.request().url().startsWith(base)?route.continue():route.abort());const phone=await mobile.newPage();await phone.goto(base);await phone.locator('.card').first().waitFor();assert.ok(await phone.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1));await phone.waitForFunction(()=>[...document.querySelectorAll('.card')].every(c=>Number(getComputedStyle(c).opacity)>.99));await phone.screenshot({path:path.join(artifacts,'mobile-home.png'),fullPage:true});
  assert.deepEqual(errors,[]);console.log(JSON.stringify({result:'PASS',checks:['guest viewing','drawer focus/escape','repeated navigation','paused hidden video','cloud favorite reload','task departure/reload/cancel','rename/delete','private ownership','mobile width'],screenshots:artifacts,fixturePlayback:!!fixture}));
 }finally{if(browser)await browser.close();child.kill();log.end();}
})().catch(error=>{console.error(error);process.exitCode=1;});
