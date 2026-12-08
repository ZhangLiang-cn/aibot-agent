'use strict'
const {test}=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const path=require('node:path')
const os=require('node:os')
const {randomBytes}=require('node:crypto')
const {startOffice,backendOfficeEnv,officeEnvironment}=require('./office-runtime.cjs')
const {createVault,openVaultBroker}=require('./credential_vault.cjs')

test('Office credentials go only to Java; the Office child has no ambient model secrets',()=>{
  const env={PATH:'path',AIBOT_OFFICE_TOKEN:'obsolete',AIBOT_OFFICE_ORIGIN:'http://evil',OPENAI_API_KEY:'secret',AIBOT_LANGGRAPH_TOKEN:'also-secret'}
  const office=officeEnvironment(env,{token:'session',root:'/fixture',dataDir:'/files',vault:{port:452,secret:'vault'}})
  assert.equal(office.AIBOT_WS_TOKEN,'session')
  assert.equal(office.AIBOT_WS_VAULT_TOKEN,'vault')
  assert.equal(office.OPENAI_API_KEY,undefined)
  assert.equal(office.AIBOT_LANGGRAPH_TOKEN,undefined)
  const backend=backendOfficeEnv(env,{url:'http://127.0.0.1:1234',token:'private'})
  assert.equal(backend.AIBOT_OFFICE_ORIGIN,'http://127.0.0.1:1234')
  assert.equal(backend.AIBOT_OFFICE_TOKEN,'private')
  assert.equal(backendOfficeEnv(env,null).AIBOT_OFFICE_TOKEN,undefined)
})

test('actual packaged Office process starts privately and closes on desktop shutdown',{
  skip:!process.env.AIBOT_TEST_OFFICE_ROOT
}, async()=>{
  const root=process.env.AIBOT_TEST_OFFICE_ROOT
  const temp=fs.mkdtempSync(path.join(os.tmpdir(),'agent-office-launch-'))
  const python=process.env.AIBOT_TEST_OFFICE_PYTHON ||
      path.join(root,'python',...(process.platform==='win32'?['python.exe']:['bin','python3']))
  let runtime
  try{
    runtime=await startOffice({python,script:path.join(__dirname,'office-launcher.py'),root,dataDir:temp,timeout:30000})
    assert.match(runtime.url,/^http:\/\/127\.0\.0\.1:\d+$/)
    assert.match(runtime.token,/^[0-9a-f]{64}$/)
    assert.equal((await fetch(runtime.url+'/api/health')).status,401)
    const h=await fetch(runtime.url+'/api/health',{headers:{Authorization:'Bearer '+runtime.token}})
    assert.equal(h.status,200)
    assert.equal((await h.json()).version,'0.8.6')
    runtime.stop()
    let stopped=false
    for(let i=0;i<35;i++){
      try{await fetch(runtime.url+'/_alive',{signal:AbortSignal.timeout(300)})}
      catch{stopped=true;break}
      await new Promise(r=>setTimeout(r,125))
    }
    assert.equal(stopped,true)
  }finally{runtime?.stop();fs.rmSync(temp,{recursive:true,force:true})}
})
