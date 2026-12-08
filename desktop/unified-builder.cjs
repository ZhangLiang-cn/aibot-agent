'use strict'
const {build}=require('./package.json')
const { extraResources, ...legacy }=build
module.exports={
 ...legacy,
 extraMetadata:{version:'0.8.0-beta.1',description:'AIBOT Agent 统一办公工作台'},
 extraResources:[
   ...extraResources.filter(x=>x.to!=='langgraph'),
   {from:'runtime/office',to:'office'},
   {from:'assets/aibot-tray.png',to:'aibot-tray.png'},
 ],
 win:{ ...legacy.win,artifactName:'AIBOT-Agent-Unified-${version}-Windows-${arch}.${ext}'},
 mac:{target:['dmg'],identity:null,category:'public.app-category.productivity',artifactName:'AIBOT-Agent-Unified-${version}-macOS-${arch}.${ext}'},
 linux:{target:['tar.gz'],executableName:'aibot-agent-desktop',extraFiles:[{from:'launch-linux.sh',to:'launch-linux.sh'}],category:'Office',artifactName:'AIBOT-Agent-Unified-${version}-Linux-${arch}.${ext}'},
}
