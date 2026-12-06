const { chromium } = require('playwright')
const assert = require('node:assert/strict')

// A browser contract test with deliberately controlled stream and review responses.
// Start the built app or Vite first; this test never reaches a real model.
const BASE = process.env.AIBOT_UI_URL || 'http://127.0.0.1:5173'
const model = { id: 'model-qa', name: '验收模型', provider: 'LM Studio', enabled: true }
const fixtures = {
  '/api/v1/models': [model],
  '/api/v1/agents': [{ id: 'agent-qa', name: 'AIBOT 本地助手', modelProfileId: model.id }],
  '/api/v1/system/status': { status: '运行正常', version: 'test' },
  '/api/v1/library': [
    { id: 'document', fileType: 'document', previewKind: 'text', previewUrl: '/api/v1/library/document/preview', name: '交付说明.pdf', origin: 'input', size: 10, mimeType: 'application/pdf' },
    { id: 'unavailable', fileType: 'document', previewKind: 'text', previewUrl: '/api/v1/library/unavailable/preview', name: '待重试.docx', origin: 'input', size: 10, mimeType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' }
  ],
  '/api/v1/tasks': [{ id: 'task', title: '测试任务', enabled: 0, interval_minutes: 60 }]
}
const draft = { id: 'draft', title: '文档任务', status: 'REVIEW_REQUIRED', verification: 'REVIEW_REQUIRED' }
const legacy = { id: 'legacy', title: '旧任务', status: 'SUCCEEDED', verification: 'LEGACY_UNVERIFIED', artifact_id: 'legacy-part' }
const event = (name, data, separator = '\n') => 'event: '+name+separator+'data: '+data+separator+separator
async function main() {
 const browser = await chromium.launch({ headless: true, executablePath: process.env.AIBOT_UI_CHROMIUM || undefined })
 try {
  const page = await browser.newPage()
  page.setDefaultTimeout(6000)
  let accepted = false, saved = false, reviewFetches = 0, attempts = 0, chatCalls = 0
  const errors = []
  page.on('pageerror', error => errors.push(error))
  await page.route('**/api/v1/**', route => {
   const request = route.request(), path = new URL(request.url()).pathname
   if (path === '/api/v1/tasks' && request.method() === 'POST'){
    assert.equal(request.postDataJSON().expectedText,'固定文本')
    assert.equal(request.postDataJSON().responseFormat,'JSON')
    saved = true
    return route.fulfill({ json: { id: 'new-task' } })
   }
   if (path === '/api/v1/tasks/runs') return route.fulfill({ json: [accepted ? { ...draft, status:'SUCCEEDED', verification:'HUMAN_ACCEPTED', artifact_id:'artifact' } : draft, legacy] })
   if (path === '/api/v1/tasks/runs/draft/review') return route.fulfill({ json: { draftText:'实际生成的草稿', reviewToken:'qa-review-'+(++reviewFetches) } })
   if (path === '/api/v1/tasks/runs/draft/accept') {
    assert.equal(request.headers()['x-aibot-review-token'], 'qa-review-'+reviewFetches)
    assert.deepEqual(request.postDataJSON(), { confirmed:true, note:'人工核对内容与需求一致' })
    if (++attempts===1) return route.fulfill({ status:409, json:{ message:'草稿已变化，请重新查看。' } })
    accepted = true
    return route.fulfill({ json: { success:true, artifactId:'artifact' } })
   }
   if (path === '/api/v1/library/document/preview') return route.fulfill({ contentType:'text/plain', body:'正文 <b>原样文本</b>' })
   if (path === '/api/v1/library/unavailable/preview') return route.fulfill({ status:404, contentType:'text/plain', body:'not found' })
   if (path === '/api/v1/chat/stream') {
    const n = ++chatCalls
    const meta = event('meta', '{"conversationId":"fixture-chat"}','\r\n')
    const partial = event('delta','残余文字','\r\n')
    return route.fulfill({contentType:'text/event-stream',body: n===1 ? meta+partial+event('error','{"message":"模型服务中断"}','\r\n') : n===2 ? meta+partial : meta+event('delta','最终答案','\r\n')+event('done','{"conversationId":"fixture-chat","message":"最终答案"}','\r\n')})
   }
   return route.fulfill({ json:fixtures[path]??[] })
  })
  await page.goto(BASE)
  await page.locator('[data-page="tasks"]').click()
  await page.getByText('文档任务 · 草稿待验收').waitFor()
  await page.getByRole('button',{name:'恢复调度'}).waitFor()
  assert.equal(await page.getByText('下载产物',{exact:true}).count(),0)
  await page.getByText('旧任务 · 旧版记录 · 未验收').waitFor()
  await page.getByText('下载旧文件',{exact:true}).waitFor()
  await page.getByRole('button',{name:'查看并验收'}).click()
  const review=page.getByRole('dialog',{name:'验收任务草稿'})
  await review.getByText('实际生成的草稿',{exact:true}).waitFor()
  const accept = review.getByRole('button',{name:'确认验收并保存'})
  assert.equal(await accept.isDisabled(),true)
  async function confirmReview(){
    await review.getByLabel('验收说明').fill(' 人工核对内容与需求一致 ')
    await review.getByLabel('我已核对草稿并接受其作为产物').check()
    await accept.click()
  }
  await confirmReview()
  await review.getByRole('alert').getByText('草稿已变化，请重新查看。').waitFor()
  assert.equal(await accept.isDisabled(),true)
  assert.equal(await page.getByText('下载产物',{exact:true}).count(),0)
  await review.getByRole('button',{name:'重新获取草稿'}).click()
  await review.getByText('实际生成的草稿',{exact:true}).waitFor()
  await confirmReview()
  await page.getByText('文档任务 · 人工已验收').waitFor()
  assert.equal(await page.getByRole('link',{name:'下载产物'}).getAttribute('href'),'/api/v1/library/artifact/download')
  await page.getByRole('button',{name:'新建任务'}).click()
  await page.getByLabel('任务名称').fill('同时测试精确匹配条件')
  await page.getByLabel('任务内容').fill('返回固定文本')
  await page.getByRole('button',{name:'结果格式',exact:true}).click()
  await page.getByRole('option',{name:'JSON 对象或数组'}).click()
  await page.getByLabel('精确匹配验收文本（选填）').fill(' 固定文本 ')
  await page.getByRole('button',{name:'创建任务'}).click()
  await page.getByText('任务已加入调度队列',{exact:true}).waitFor()
  assert.equal(saved,true)
  await page.locator('[data-page="library"]').click()
  await page.locator('.library-row').filter({hasText:'交付说明.pdf'}).getByRole('button',{name:'预览'}).click()
  const preview=page.getByRole('dialog',{name:'交付说明.pdf'})
  await preview.locator('pre').getByText('正文 <b>原样文本</b>',{exact:true}).waitFor()
  assert.equal(await preview.locator('pre b').count(),0)
  await preview.getByRole('button',{name:'下载原文件'}).waitFor()
  await preview.getByRole('button',{name:'关闭',exact:true}).click()
  await page.locator('.library-row').filter({hasText:'待重试.docx'}).getByRole('button',{name:'预览'}).click()
  await page.getByRole('dialog',{name:'待重试.docx'}).getByRole('alert').getByText('暂时无法读取文本预览，可下载原文件。').waitFor()
  await page.getByRole('button',{name:'关闭',exact:true}).click()
  await page.locator('[data-page="home"]').click()
  for(const text of ['测试模型报错','测试连接断开','测试正常结束']){
   await page.getByRole('textbox',{name:'消息内容'}).fill(text)
   await page.getByRole('button',{name:'发送',exact:true}).click()
   await page.getByRole('button',{name:'发送',exact:true}).waitFor()
  }
  assert.equal(await page.locator('.message-terminal.error').count(),2)
  await page.locator('.message-terminal.error').first().getByText('模型服务中断').waitFor()
  await page.locator('.message-terminal.error').last().getByText('连接结束，但没有收到回答完成确认。').waitFor()
  assert.equal(await page.getByText('下方仅为已接收的片段，不是完整回答。').count(),2)
  await page.locator('.message-row.assistant').last().getByText('最终答案',{exact:true}).waitFor()
  assert.equal(await page.locator('.message-row.assistant').last().locator('.message-terminal').count(),0)
  assert.deepEqual(errors,[])
  console.log('Task review gating and conflicting token recovery, inert text preview and preview failure, terminal chat errors and clean completion passed.')
 } finally { await browser.close() }
}
main().catch(error=>{ console.error(error); process.exitCode=1 })
