'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');
const assert = require('node:assert/strict');
const { spawnSync } = require('node:child_process');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const base = process.env.AIBOT_UI_URL || 'http://127.0.0.1:8080';
const output = process.env.AIBOT_QA_OUTPUT || '/tmp/aibot-unified-browser';
const officeDirect = process.env.AIBOT_QA_OFFICE_DIRECT;
const runId = Date.now().toString(36);
const report = [];
async function check(name, f) {
  try { await f(); report.push({ name, status:'passed' }); }
  catch (error) { report.push({ name, status:'failed', error: String(error.message || error) }); }
  console.log(report.at(-1).status, name, (report.at(-1).error||'').split('\n')[0]);
}
function pdf(text) {
  const stream = `BT /F1 18 Tf 30 750 Td (${text}) Tj ET\n`;
  const objects = [
    '<</Type /Catalog /Pages 2 0 R>>',
    '<</Type /Pages /Count 1 /Kids [3 0 R]>>',
    '<</Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources <</Font <</F1 5 0 R>>>>>>',
    `<</Length ${Buffer.byteLength(stream)}>>\nstream\n${stream}endstream`,
    '<</Type /Font /Subtype /Type1 /BaseFont /Helvetica>>'
  ];
  let body = '%PDF-1.4\n';
  const offsets = objects.map((obj,i) => { const offset = Buffer.byteLength(body); body += `${i+1} 0 obj\n${obj}\nendobj\n`; return offset; });
  const pos = Buffer.byteLength(body);
  body += `xref\n0 6\n0000000000 65535 f \n${offsets.map(n=>`${String(n).padStart(10,'0')} 00000 n \n`).join('')}trailer\n<</Size 6 /Root 1 0 R>>\nstartxref\n${pos}\n%%EOF\n`;
  return Buffer.from(body);
}
async function wordCheck(download) {
  const dest = path.join(output, 'sample.docx');
  await download.saveAs(dest);
  const r = spawnSync(process.env.PYTHON || 'python3', ['-c', "from zipfile import ZipFile; from xml.etree.ElementTree import fromstring; from sys import argv; z=ZipFile(argv[1]); assert z.testzip() is None; assert any('验收测试' in (e.text or '') for e in fromstring(z.read('word/document.xml')).iter())", dest], { encoding:'utf8' });
  assert.equal(r.status, 0, r.stderr);
}
async function clickText(scope,label) {
  await scope.getByRole('button',{name:label,exact:true}).first().click();
}
async function goOffice(page) {
  if (officeDirect) {
    await page.goto(officeDirect);
    return page;
  }
  await page.goto(base,{waitUntil:'domcontentloaded',timeout:15000});
  await page.locator('[data-page="office"]').first().click();
  return page.frameLocator('iframe[title="办公工作台"]');
}
(async()=>{
  await fs.mkdir(output,{recursive:true});
  const browser = await chromium.launch({
    executablePath:process.env.AIBOT_UI_CHROMIUM || undefined,
    args:process.env.AIBOT_QA_TEST_UNSANDBOXED === '1' ? ['--no-sandbox','--disable-dev-shm-usage'] : []
  });
  const ctx = await browser.newContext({viewport:{width:1440,height:900},acceptDownloads:true});
  const page = await ctx.newPage();
  page.setDefaultTimeout(7500);
  const exceptions=[];
  page.on('pageerror', (e)=>exceptions.push(String(e.message || e)));
  const nav = page.getByRole('navigation',{name:'主导航'});
  try {
    if (!officeDirect) {
      await check('Agent 首页',async()=>{await page.goto(base,{waitUntil:'domcontentloaded',timeout:15000});await page.getByRole('textbox',{name:'消息内容'}).waitFor()});
      for(const [label,heading] of [
        ['任务管理','任务执行与定时任务'],['资料库','资料库'],['长期记忆','长期记忆'],
        ['专家中心','能力中心'],['技能中心','能力中心'],['连接器中心','能力中心'],
        ['应用商店','能力中心'],['系统设置','系统设置'],['模型中心','系统设置']
      ]) {
        await check('Agent 点击 '+label,async()=>{
          await (label==='系统设置'?page.locator('.sidebar-bottom button[title="系统设置"]'):nav.locator('button[title="'+label+'"]')).first().click();
          await page.getByRole('heading',{name:heading,exact:true}).first().waitFor();
        });
      }
      await check('Agent 长期记忆保存与检索',async()=>{
        await nav.locator('button[title="长期记忆"]').click();
        await clickText(page,'新增记忆');
        const title='融合验收-'+runId;
        await page.getByLabel('标题',{exact:true}).fill(title);
        await page.getByLabel('记忆内容',{exact:true}).fill('独立测试会话；勿用于正式业务。');
        const saved=page.waitForResponse(r=>r.url().endsWith('/api/v1/memories')&&r.request().method()==='POST');
        await clickText(page,'保存记忆');
        const response=await saved;
        try{assert.ok(response.ok(),await response.text());} finally {if(!response.ok()) await page.goto(base,{waitUntil:'domcontentloaded',timeout:15000});}
        await page.getByRole('heading',{name:title,exact:true}).waitFor();
        await page.getByPlaceholder('搜索记忆').fill(title);
        await page.getByRole('heading',{name:title,exact:true}).waitFor();
      });
      await check('Agent 工作台能力菜单可切换',async()=>{
        await page.goto(base,{waitUntil:'domcontentloaded',timeout:15000});
        await nav.locator('button[title="新对话"]').click();
        await clickText(page,'添加能力');
        const dialog=page.getByRole('dialog',{name:'添加能力'});
        for(const label of ['专家','连接器','技能 / Skill']) {
          await clickText(dialog,label);
          assert.equal(await dialog.getByRole('button',{name:label,exact:true}).getAttribute('aria-pressed'),'true');
        }
        await clickText(dialog,'完成');
      });
      await check('Agent 本机操作默认需许可',async()=>{
        await page.goto(base,{waitUntil:'domcontentloaded',timeout:15000});
        await clickText(page,'控制电脑');
        const setting=page.getByRole('checkbox',{name:'允许 AIBOT Agent 控制这台电脑'});
        await setting.waitFor();
        assert.equal(await setting.isChecked(),false);
        await clickText(page,'取消');
      });
    }
    if (!officeDirect) {
      await check('Agent 草稿与已选资料交接到办公助手',async()=>{
        await page.goto(base,{waitUntil:'domcontentloaded',timeout:15000});
        await nav.locator('button[title="新对话"]').click();
        await page.getByRole('textbox',{name:'消息内容'}).fill('草稿验收 '+runId);
        const name='跨引擎附件-'+runId+'.txt';
        // Seed only synthetic QA content through the normal Library API.
        const seeded=await ctx.request.post(base+'/api/v1/library',{multipart:{file:{name,mimeType:'text/plain',buffer:Buffer.from('合并验收附件')},origin:'input'}});
        assert.ok(seeded.ok(),await seeded.text());
        await nav.locator('button[title="资料库"]').click();
        await page.getByText(name,{exact:true}).first().waitFor();
        await nav.locator('button[title="新对话"]').click();
        await page.getByRole('textbox',{name:'消息内容'}).fill('草稿验收 '+runId);
        const attach=await page.getByRole('button',{name:'选择资料',exact:true}).count();
        if(attach) await clickText(page,'选择资料'); else await clickText(page,'添加资料');
        await page.getByLabel(name,{exact:true}).check();
        await clickText(page,'完成');
        await clickText(page,'交给办公工作台');
        const frame=page.frameLocator('iframe[title="办公工作台"]');
        const textbox=frame.getByRole('textbox',{name:'输入消息'});
        await textbox.waitFor();
        await frame.getByText(name,{exact:false}).first().waitFor({timeout:20000});
        assert.equal(await textbox.inputValue(),'草稿验收 '+runId);
      });
    }
    let office;
    await check(officeDirect?'WorkStation 独立基线入口':'Agent 页内打开办公工作台',async()=>{
      office=await goOffice(page);
      await office.getByRole('textbox',{name:'输入消息'}).waitFor();
    });
    if (!office) throw Error('Office was not opened');
    for(const label of ['项目工作区','专家 · 技能 · 连接器','定时任务','资料库','发现','系统设置','对话助手']){
      await check('Office 点击 '+label,async()=>{
        const button=office.getByRole('button',{name:label,exact:true}).first();
        await button.click();
        if(label==='对话助手') await office.getByRole('textbox',{name:'输入消息'}).waitFor();
        else await office.getByRole('heading',{name:label,exact:true}).first().waitFor();
      });
    }
    await check('Office 引用技能可展开',async()=>{
      await clickText(office,'引用专家或技能');
      await office.getByRole('button',{name:'AIBOT 文档中心',exact:true}).waitFor();
      await clickText(office,'关闭引用面板');
    });
    await check('Office Word 真正生成、浏览器下载和核对正文',async()=>{
      await office.getByRole('textbox',{name:'输入消息'}).fill('制作 Word\n验收测试正文 ABC123');
      await clickText(office,'发送消息');
      const file=office.getByRole('button',{name:/下载.*Word|下载.*\.docx/}).first();
      await file.waitFor({timeout:30000});
      const pending=page.waitForEvent('download');
      await file.click();
      await wordCheck(await pending);
    });
    if (!officeDirect) {
      await check('Office 交付物存入 Agent 资料库',async()=>{
        const button=office.getByRole('button',{name:'存入 Agent 资料库',exact:true}).last();
        const saved=page.waitForResponse(r=>r.url().includes('/api/v1/library?origin=output')&&r.request().method()==='POST');
        await button.click();
        assert.ok((await saved).ok());
        await nav.locator('button[title="资料库"]').click();
        await page.getByRole('heading',{name:'资料库',exact:true}).first().waitFor();
        await page.getByText(/\.docx/).first().waitFor();
        office=await goOffice(page);
        await office.getByRole('textbox',{name:'输入消息'}).waitFor();
      });
    }
    await check('Office 浏览器上传两份 PDF 和下载合并件',async()=>{
      const chooser=page.waitForEvent('filechooser');
      await clickText(office,'上传文件');
      const input=await chooser;
      const a='merge-A-'+runId+'.pdf', b='merge-B-'+runId+'.pdf';
      const uploads=[];
      const onUpload=r=>{if(r.url().includes('/files/stream')&&r.request().method()==='POST') uploads.push(r.status());};
      page.on('response',onUpload);
      await input.setFiles([
        {name:a,mimeType:'application/pdf',buffer:pdf('Acceptance page one')},
        {name:b,mimeType:'application/pdf',buffer:pdf('Acceptance page two')}
      ]);
      try { await office.getByText(b,{exact:false}).first().waitFor({timeout:15000}); } catch (e) { throw Error('浏览器上传响应: '+uploads.join(',')+'；'+await office.locator('body').innerText({timeout:5000})); } finally {page.off('response',onUpload);}
      assert.deepEqual(uploads,[200,200]);
      await office.getByRole('textbox',{name:'输入消息'}).fill('按附件顺序合并这两份 PDF。');
      await clickText(office,'发送消息');
      const file=office.getByRole('button',{name:/下载.*合并.*\.pdf/}).first();
      await file.waitFor({timeout:30000});
      const pending=page.waitForEvent('download');
      await file.click();
      const down=await pending;
      const name=path.join(output,'merged.pdf');
      await down.saveAs(name);
      const content=(await fs.readFile(name)).toString('latin1');
      assert.match(content,/\/Count\s+2\b/);
      assert.match(content,/Acceptance page one/);
      assert.match(content,/Acceptance page two/);
    });
    await check('页面未抛出 JavaScript 异常',async()=>assert.deepEqual(exceptions,[]));
    await page.screenshot({path:path.join(output,'office-browser.png'),animations:'disabled'});
  } catch(error) {
    report.push({name:'验收会话初始化/截图',status:'failed',error:String(error)});
  } finally {
    await browser.close();
    await fs.writeFile(path.join(output,'result.json'),JSON.stringify({target:officeDirect?'workstation-standalone':'unified-web',checks:report},null,2));
    if(report.some(x=>x.status!=='passed')) {for(const x of report.filter(x=>x.status!=='passed'))console.error(x.name,x.error);process.exitCode=1}
  }
})().catch(e=>{console.error(e);process.exitCode=1});
