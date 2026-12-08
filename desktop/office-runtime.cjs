'use strict'
const {randomBytes}=require('node:crypto')
const {spawn}=require('node:child_process')
const {createInterface}=require('node:readline')
const {setTimeout:delay}=require('node:timers/promises')
const path=require('node:path')

const BASE_ENV = new Set(['PATH','SYSTEMROOT','WINDIR','HOME','USERPROFILE','TEMP','TMP','TMPDIR','LOCALAPPDATA','APPDATA','LANG','LC_ALL','DISPLAY','WAYLAND_DISPLAY','XDG_RUNTIME_DIR','DBUS_SESSION_BUS_ADDRESS','TESSDATA_PREFIX','PROGRAMFILES','PROGRAMFILES(X86)','COMSPEC','AIBOT_OFFICE_ENTERPRISE_BASE','AIBOT_OFFICE_ENTERPRISE_MODEL'])

function officeEnvironment(env,{token,dataDir,vault,root,nodeExecutable}) {
  const safe=Object.fromEntries(Object.entries(env).filter(([k])=>BASE_ENV.has(k.toUpperCase())))
  const pathKey=Object.keys(safe).find(k=>k.toUpperCase()==='PATH')||'PATH'
  safe[pathKey]=[path.join(root,'office-runtime','bin'),path.join(root,'tesseract-runtime','bin'),safe[pathKey]||''].join(path.delimiter)
  return {...safe, AIBOT_WS_TOKEN:token,AIBOT_WS_DATA:dataDir,AIBOT_WS_DESKTOP:'0',
    AIBOT_WS_VAULT_PORT:vault?String(vault.port):'',AIBOT_WS_VAULT_TOKEN:vault?.secret||'',
    AIBOT_WS_NODE:nodeExecutable||'',PYTHONNOUSERSITE:'1',PYTHONDONTWRITEBYTECODE:'1',LANGSMITH_TRACING:'false',LANGCHAIN_TRACING_V2:'false'}
}

function announce(child,signal){
  return new Promise((resolve,reject)=>{
    const reader=createInterface({input:child.stdout,crlfDelay:Infinity})
    const stop=()=>fail(new Error('办公运行时启动超时'))
    const exited=()=>fail(new Error('办公运行时启动时退出'))
    let settled=false
    function finish(fn,value){
      if(settled)return
      settled=true
      reader.close()
      child.stdout.resume()
      child.off('error',fail)
      child.off('exit',exited)
      signal.removeEventListener('abort',stop)
      fn(value)
    }
    function fail(error){finish(reject,error)}
    child.once('error',fail)
    child.once('exit',exited)
    signal.addEventListener('abort',stop,{once:true})
    reader.on('line',line=>{
      const found=/^WORKSTATION_PORT=([1-9][0-9]{0,4})$/.exec(line)
      if(found && Number(found[1])<=65535)finish(resolve,Number(found[1]))
    })
  })
}

async function startOffice({python,script,root,dataDir,vault,nodeExecutable,env=process.env,timeout=30000,onExit=()=>{}}){
  const token=randomBytes(32).toString('hex')
  const child=spawn(python,['-I','-B','-u',script,root],{
    cwd:root,env:officeEnvironment(env,{token,dataDir,vault,root,nodeExecutable}),
    stdio:['pipe','pipe','ignore'],windowsHide:true
  })
  let stopping=false,ready=false,exited=false
  child.stdin.on('error',()=>{})
  child.on('error',()=>{})
  child.once('exit',()=>{exited=true;if(ready&&!stopping)onExit()})
  function stop(){
    if(stopping)return
    stopping=true
    child.stdin.end()
    const timer=setTimeout(()=>{if(child.pid&&!exited)child.kill()},3500)
    timer.unref()
    child.once('exit',()=>clearTimeout(timer))
  }
  try{
    const signal=AbortSignal.timeout(timeout)
    const port=await announce(child,signal)
    const url='http://127.0.0.1:'+port
    while(!signal.aborted&&!exited){
      try{
        const r=await fetch(url+'/api/health',{headers:{Authorization:'Bearer '+token},signal:AbortSignal.any([signal,AbortSignal.timeout(700)])})
        const health=r.ok?await r.json():null
        if(health?.ok===true&&health.name==='AIBOT WorkStation'&&!exited){
          ready=true
          return {url,token,stop}
        }
      }catch{}
      await delay(100)
    }
    throw new Error('办公运行时健康检查失败')
  }catch(error){stop();throw error}
}

function backendOfficeEnv(env,runtime){
  const safe=Object.fromEntries(Object.entries(env).filter(([key])=>!/^AIBOT_OFFICE_(?:ORIGIN|TOKEN)$/i.test(key)))
  if(runtime)Object.assign(safe,{AIBOT_OFFICE_ORIGIN:runtime.url,AIBOT_OFFICE_TOKEN:runtime.token})
  return safe
}

module.exports={startOffice,backendOfficeEnv,officeEnvironment}
