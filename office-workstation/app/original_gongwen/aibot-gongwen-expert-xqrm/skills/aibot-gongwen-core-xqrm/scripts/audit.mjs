#!/usr/bin/env node
// WorkBuddy expert optional local numeric audit. Node.js builtins only.
import fs from 'node:fs';
import {analyze,DEFAULT_PROFILES} from './audit-core.mjs';
const argv=process.argv.slice(2);
if(argv.includes('--list')) {console.log(Object.keys(DEFAULT_PROFILES).join('\n'));process.exit(0);}
if(argv.includes('--help')||!argv.length) {
 console.log('用法：node audit.mjs 草稿.md [--genre 文种] [--match] [--json] [--output 结果.json]\n'+'文种: '+Object.keys(DEFAULT_PROFILES).join('、')); process.exit(argv.length?0:2);
}
const file=argv.find(a=>!a.startsWith('-')&&(!argv.includes('--genre')||a!==argv[argv.indexOf('--genre')+1])&&(!argv.includes('--output')||a!==argv[argv.indexOf('--output')+1]));
const genre=argv.includes('--genre')?argv[argv.indexOf('--genre')+1]:'';
const output=argv.includes('--output')?argv[argv.indexOf('--output')+1]:'';
if(!file||!fs.existsSync(file)) {console.error('找不到草稿文件：'+String(file)); process.exit(2);}
try {
 const result=analyze(fs.readFileSync(file,'utf8'),genre);
 const isJson=argv.includes('--json');
 if(isJson){const json=JSON.stringify(result,null,2);console.log(json);if(output)fs.writeFileSync(output,json+'\n','utf8');}
 else {
 console.log('公文助手专业版｜离线数值体检');
 console.log('选择文种：'+result.selectedGenre+'\n');
 for(const [key,row] of Object.entries(result.comparison.compare)) console.log(`${row.within?'·':'!'} ${row.name}: ${row.value}（参考 ${row.range[0]}–${row.range[1]}）`);
 console.log('\n可能文体：'+result.genreMatch.slice(0,3).map(x=>x.genre+' / 偏差 '+x.distance).join('；'));
 console.log('\n问题提醒：');if(result.warnings.length)for(const w of result.warnings) console.log('['+w.level+'] '+w.message);else console.log('未触发数值提醒；仍需人工审核事实与口径。');
 console.log('\n'+result.note);
 if(output)fs.writeFileSync(output,JSON.stringify(result,null,2)+'\n','utf8');
 }
}catch(error){console.error('体检失败：'+error.message);process.exit(1);}
