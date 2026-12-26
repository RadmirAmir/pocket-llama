const {chromium}=require('playwright');
const path=require('node:path'),assert=require('node:assert/strict');
(async()=>{
 const browser=await chromium.launch({headless:true,executablePath:process.env.CHAT_QA_BROWSER||undefined,args:['--no-sandbox','--disable-dev-shm-usage']});
 const page=await browser.newPage({viewport:{width:393,height:852}}),errors=[];page.on('pageerror',e=>errors.push(e.message));
 await page.addInitScript(()=>{
  window.calls=[];window.consent=[];
  window.Pocket={appearance(){return 'light';},ready(){setTimeout(()=>{PocketEvents({type:'boot',data:{messages:[],webConnected:true}});PocketEvents({type:'state',data:{ready:true,model:'Qwen.gguf',context:4096,backend:'cpu'}});PocketEvents({type:'ragState',data:{modelReady:true,working:false}});},0);},
   rag(){},save(text){window.saved=JSON.parse(text);},setWebSearch(enabled){window.consent.push(enabled);},send(id,text){window.calls.push({id,body:JSON.parse(text)});},
   openWebSource(url){window.openedUrl=url;},newChat(){PocketEvents({type:'reset',data:{}});},refresh(){},copy(){},report(){},stop(){},settings(){},back(){}};
 });
 await page.goto('file://'+path.resolve(__dirname,'../app/src/main/assets/chat.html'));
 await page.getByText('Модель готова',{exact:true}).waitFor();
 await page.locator('#tools').click();assert(!(await page.locator('#webEnabled').isChecked()),'Persisted history cannot enable search');
 const disclosure=await page.locator('#webDescription').innerText();
 for(const name of ['Bing','Википеди','Google Новост','Bing News','IP-адрес','личные сведения','трёх'])assert(disclosure.includes(name),'search disclosure missing '+name);
 assert(!/Brave|DuckDuckGo/.test(disclosure),'only actual search providers are listed');
 await page.locator('#webEnabled').click();assert(!(await page.locator('#webEnabled').isChecked()),'Checkbox waits for native consent');
 assert.deepEqual(await page.evaluate(()=>window.consent),[true]);
 await page.evaluate(()=>PocketEvents({type:'webState',data:{enabled:false}}));assert(!(await page.locator('#webEnabled').isChecked()));
 await page.locator('#webEnabled').click();await page.evaluate(()=>PocketEvents({type:'webState',data:{enabled:true}}));
 assert(await page.locator('#webEnabled').isChecked());assert(await page.locator('#webBadge').isVisible());
 assert((await page.locator('.footnote').innerText()).includes('ИНТЕРНЕТ'));
 await page.locator('#ragEnabled').check();await page.locator('#closeTools').click();
 await page.evaluate(()=>PocketEvents({type:'attachment',data:{id:'private',kind:'text',name:'Личный файл.txt',bytes:30,text:'PRIVATE_ATTACHMENT_123'}}));
 await page.locator('#input').fill('Когда появился SearXNG?');await page.locator('#send').click();
 const sent=await page.evaluate(()=>window.calls[0]);assert.equal(sent.body.web,true);assert.equal(sent.body.rag,true);
 assert.equal(sent.body.web_query,undefined);assert.equal(sent.body.rag_query,undefined);assert(sent.body.messages.some(m=>typeof m.content==='string'&&m.content.includes('PRIVATE_ATTACHMENT_123')),'Attachment remains available to local model');
 await page.evaluate(id=>{PocketEvents({type:'agentStatus',data:{id,phase:'planning',calls:0}});},sent.id);
 await page.waitForFunction(()=>document.querySelector('.live-note').textContent.includes('Выбирает следующий шаг'));
 await page.evaluate(id=>PocketEvents({type:'agentStep',data:{id,step:1,tool:'web_search',query:'SearXNG project first release',state:'running'}}),sent.id);
 await page.waitForFunction(()=>document.querySelector('.live-note').textContent.includes('SearXNG ищет'));
 await page.evaluate(id=>{
  PocketEvents({type:'agentStep',data:{id,step:1,tool:'web_search',query:'SearXNG project first release',state:'done',count:1}});
  PocketEvents({type:'agentStatus',data:{id,phase:'planning',calls:1}});
  PocketEvents({type:'agentStep',data:{id,step:2,tool:'web_search',query:'SearXNG release history',state:'running'}});
  PocketEvents({type:'agentStep',data:{id,step:2,tool:'web_search',query:'SearXNG release history',state:'done',count:1}});
  PocketEvents({type:'agentStatus',data:{id,phase:'answering',reason:'answer',calls:2}});
  PocketEvents({type:'webSources',data:{id,result:{query:'SearXNG release history',queries:['SearXNG project first release','SearXNG release history'],sources:[{citation:'W1',title:'<img src=x onerror=alert(1)>',url:'https://example.org/search',text:'Quoted search snippet.'}],failedEngines:['google'],contextLimited:true}}});PocketEvents({type:'chunk',data:{id,content:'Подтверждено источником [W1].'}});PocketEvents({type:'complete',data:{id,reason:'stop',usage:{completion_tokens:8}}});},sent.id);
 assert.equal(await page.locator('.agent-action').count(),2,'Multiple agent steps stay visible');
 await page.locator('.agent-actions summary').click();assert((await page.locator('.agent-actions').innerText()).includes('SearXNG release history'));
 assert.equal(await page.evaluate(()=>window.saved.messages.at(-1).agent.steps.length),2,'Agent actions persist in encrypted history');
 await page.locator('.citation').click();assert.equal(await page.evaluate(()=>window.openedUrl),'https://example.org/search');
 assert.equal(await page.locator('.web-sources img').count(),0,'Untrusted result titles remain text');
 await page.locator('.web-sources summary').click();assert((await page.locator('.web-sources').innerText()).includes('Часть поисковиков недоступна: google'));
 assert.equal(await page.evaluate(()=>window.saved.messages.at(-1).web.sources.length),1,'Sources persist with encrypted chat history');
 await page.locator('#tools').click();await page.screenshot({path:path.resolve(__dirname,'../build/search-tools-qa.png'),fullPage:true});
 await page.setViewportSize({width:320,height:720});assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'Tools fit a narrow phone');
 await page.locator('#closeTools').click();
 const detail='Интернет-поиск не получил результаты. Википедия: истекло время ожидания';
 for(const outcome of ['mixed','empty','failed']){
  await page.locator('#input').fill('Проверь по заметкам и в интернете');await page.locator('#send').click();
  const current=await page.evaluate(()=>window.calls.at(-1).id);
  await page.evaluate(({id,outcome,detail})=>{
   const query='SearXNG release';
   PocketEvents({type:'agentStep',data:{id,step:1,tool:'web_search',query,state:'empty',count:0}});
   const result={query,sources:[],error:'RAW_PROVIDER_ERROR',diagnostics:[{reason:'RAW_REASON'}]};
   if(outcome!=='empty')Object.assign(result,{message:detail,failedEngines:['wikipedia']});
   PocketEvents({type:'webSources',data:{id,result}});
   if(outcome==='failed')PocketEvents({type:'failed',data:{id,message:detail}});
   else{
    PocketEvents({type:'chunk',data:{id,content:'Ответ по заметкам.'}});
    PocketEvents({type:'complete',data:{id,reason:'stop'}});
   }
  },{id:current,outcome,detail});
  const reply=page.locator('article.assistant').last();
  await reply.locator('.web-sources summary').click();await reply.locator('.agent-actions summary').click();
  const displayed=await reply.textContent();
  assert.equal(displayed.split(detail).length-1,outcome==='empty'?0:1,'Only one localized diagnostic per reply');
  assert.equal(displayed.includes('Подходящих фрагментов не найдено.'),outcome==='empty');
  assert(!/RAW_PROVIDER_ERROR|RAW_REASON|Часть поисковиков недоступна/.test(displayed),'Empty replies omit raw errors and repeated provider names');
  if(outcome==='failed')assert((await reply.locator('.note.error').textContent()).includes(detail));
  if(outcome==='mixed')assert((await reply.locator('.web-sources').innerText()).includes(detail));
  assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'Search diagnostics fit a narrow phone');
 }
 await page.locator('#new').click();
 assert(await page.locator('#webBadge').isHidden());assert.equal(await page.evaluate(()=>window.consent.at(-1)),false,'New chat revokes native search permission');
 await page.locator('#input').fill('Привет');await page.locator('#send').click();
 const second=await page.evaluate(()=>window.calls.at(-1));
 await page.evaluate(id=>{PocketEvents({type:'agentStatus',data:{id,phase:'planning',calls:0}});PocketEvents({type:'agentStatus',data:{id,phase:'answering',reason:'answer',calls:0}});PocketEvents({type:'chunk',data:{id,content:'Привет!'}});PocketEvents({type:'complete',data:{id,reason:'stop'}});},second.id);
 await page.locator('.agent-actions summary').click();assert((await page.locator('.agent-actions').innerText()).includes('Инструменты не понадобились'));
 await page.locator('#input').fill('Продолжай');await page.locator('#send').click();const third=await page.evaluate(()=>window.calls.at(-1));
 await page.evaluate(id=>{PocketEvents({type:'agentStep',data:{id,step:1,tool:'web_search',query:'<img src=x onerror=alert(1)>',state:'running'}});PocketEvents({type:'complete',data:{id,reason:'cancelled'}});},third.id);
 assert.equal(await page.locator('.agent-action img').count(),0,'Queries stay plain text');
 assert.equal(await page.evaluate(()=>window.saved.messages.at(-1).agent.steps[0].state),'cancelled');
 assert.deepEqual(errors,[]);await browser.close();
 console.log('PASS: native consent, RAG coexistence, agent planning and multiple queries, persisted actions, safe sources, citations and mobile layout');
})().catch(e=>{console.error(e);process.exit(1);});
