// 独立研发的公文材料检查引擎（纯函数，无网络、无第三方依赖）
// 所有区间为编辑启发值，不是任何第三方语料统计复现。
const DEFAULT_PROFILES = {"调研报告":{"family":"公文","length":[2300,4400],"sentence":[40,72],"h1":[2,5],"h2":[3,15],"h3":[0,4],"enumerations":[1,15],"dunhaoPerK":[12,34],"must":[0,5],"require":[10,45],"suggest":[1,12]},"领导讲话":{"family":"公文","length":[2200,4800],"sentence":[38,78],"h1":[2,5],"h2":[2,12],"h3":[0,3],"enumerations":[1,12],"dunhaoPerK":[12,36],"must":[0,6],"require":[15,65],"suggest":[0,9]},"工作意见":{"family":"公文","length":[2000,4600],"sentence":[37,78],"h1":[3,7],"h2":[5,20],"h3":[0,5],"enumerations":[0,8],"dunhaoPerK":[15,40],"must":[0,8],"require":[10,70],"suggest":[0,8]},"经验材料":{"family":"公文","length":[1900,4800],"sentence":[38,78],"h1":[2,5],"h2":[0,12],"h3":[0,6],"enumerations":[1,13],"dunhaoPerK":[10,32],"must":[0,6],"require":[6,42],"suggest":[0,10]},"工作方案":{"family":"公文","length":[1700,5200],"sentence":[34,78],"h1":[3,8],"h2":[4,17],"h3":[0,22],"enumerations":[0,8],"dunhaoPerK":[9,34],"must":[0,10],"require":[8,48],"suggest":[0,12]},"经验总结":{"family":"公文","length":[1700,3600],"sentence":[38,88],"h1":[2,5],"h2":[0,11],"h3":[0,4],"enumerations":[0,12],"dunhaoPerK":[12,40],"must":[0,5],"require":[4,38],"suggest":[0,6]},"党建短材料":{"family":"基层短文","length":[650,1600],"sentence":[28,76],"h1":[0,1],"h2":[0,2],"h3":[0,1],"enumerations":[0,3],"dunhaoPerK":[8,38],"must":[0,3],"require":[0,12],"suggest":[0,6]}};
const METRICS = {
  length:'可见文字数', sentence:'平均句长', h1:'一级编号数',h2:'二级编号数',h3:'三级编号数',
  enumerations:'分点标记',dunhaoPerK:'每千字顿号数',must:'强约束词',require:'工作要求词',suggest:'建议词'
};
function count(text, pattern) { return (text.match(pattern)||[]).length; }
function stripFormatting(source) {
  return String(source||'').replace(/^---\s*\n[\s\S]*?\n---\s*\n/,'')
    .replace(/```[\s\S]*?```/g,'').replace(/`[^`]*`/g,'')
    .replace(/^\s*#{1,6}\s+/gm,'').replace(/\*\*/g,'').replace(/\[([^\]]+)\]\([^)]*\)/g,'$1');
}
function extractText(source) {
  const lines=stripFormatting(source).split(/\r?\n/);
  const heads={h1:0,h2:0,h3:0};
  const words=[];
  for (const line of lines) {
    const t=line.trim(); if(!t) continue;
    if(/^[一二三四五六七八九十百]{1,4}[、．.]\s*\S/.test(t)) heads.h1++;
    else if(/^[（(][一二三四五六七八九十百]{1,4}[）)]\s*\S/.test(t)) heads.h2++;
    else if(/^(?:\d{1,2}[.．、]|[（(]\d{1,2}[)）])\s*\S/.test(t)) heads.h3++;
    words.push(t);
  }
  return {heads,body:words.join('\n'),paragraphs:words.length};
}
function calculate(source){
  const {heads,body,paragraphs}=extractText(source);
  const characters=Array.from(body.matchAll(/[\p{Script=Han}A-Za-z0-9]/gu)).length;
  const sentences=body.split(/[。！？!?；;]+/u).map(s=>s.trim()).filter(s=>s.length>0);
  const lengths=sentences.map(s=>Array.from(s.matchAll(/[\p{Script=Han}A-Za-z0-9]/gu)).length);
  const avg=lengths.length?lengths.reduce((a,b)=>a+b,0)/lengths.length:0;
  const max=lengths.length?Math.max(...lengths):0;
  const quotes=[...body.matchAll(/[“「『]([^”」』\n]+)[”」』]/gu)].map(x=>x[1]);
  const aliases=body.match(/【(?:待补|待核对)[^】]*】/g)||[];
  const noCommon=text=>count(body,text);
  const stats={
    length:characters,sentence:+avg.toFixed(1),sentenceCount:sentences.length,maxSentence:max,
    h1:heads.h1,h2:heads.h2,h3:heads.h3,paragraphs,
    enumerations:count(body,/(?:一是|二是|三是|四是|五是|六是|首先|其次|再次)/g),
    dunhaoPerK:characters?+(count(body,/、/g)*1000/characters).toFixed(1):0,
    must:count(body,/(?:必须|应当|不得|严禁|一律禁止)/g),
    require:count(body,/(?:确保|切实|压实|严格落实|加强|推进|做好|落实到位)/g),
    suggest:count(body,/(?:建议|宜|可考虑|可以探索|有必要)/g),
    percentage:count(body,/(?:\d+(?:\.\d+)?\s*[%％]|百分之[零一二三四五六七八九十百千万两\d]+)/g),
    dunhao:count(body,/、/g),colon:count(body,/：/g),dash:count(body,/——|—/g),
    shortQuotes:quotes.filter(x=>x.length<=15).length,longQuotes:quotes.filter(x=>x.length>=20).length,
    placeholders:aliases.length, filler:count(body,/(?:高度重视|持续深化|凝心聚力|赋能发展|全面提升|形成合力|提质增效|扎实推进|筑牢根基|精准发力)/g)
  };
  return stats;
}
const FIELDS=['length','sentence','h1','h2','h3','enumerations','dunhaoPerK','must','require','suggest'];
function deviation(value,range){
  const [min,max]=range;
  if(value>=min&&value<=max) return 0;
  const w=Math.max(1,max-min);
  return Math.min(3,(value<min?min-value:value-max)/w);
}
function compare(stats,genre) {
 const p=DEFAULT_PROFILES[genre];
 if(!p) throw new Error('不支持的文体：'+genre);
 const ref={};const weights={length:1.3,sentence:1,h1:2.8,h2:1.3,h3:.9,enumerations:.7,dunhaoPerK:1,must:.4,require:.6,suggest:.3};
 let sum=0,allWeight=0;
 for(const k of FIELDS) {
   const actual=stats[k],range=p[k],distance=deviation(actual,range);
   ref[k]={name:METRICS[k],value:actual,range,within:distance===0,distance:+distance.toFixed(3)};
   sum+=weights[k]*distance;allWeight+=weights[k];
 }
 return {genre,family:p.family,distance:+(sum/allWeight).toFixed(3),compare:ref};
}
function match(stats){
 return Object.keys(DEFAULT_PROFILES).map(name=>compare(stats,name))
   .sort((a,b)=>a.distance-b.distance).map((r,i)=>({rank:i+1,genre:r.genre,distance:r.distance,family:r.family}));
}
function analyze(source,genre=''){ 
 const stats=calculate(source);
 const ranking=match(stats);
 const selected=genre||ranking[0].genre;
 if(!DEFAULT_PROFILES[selected]) throw new Error('未收录文种：'+selected+'；可用文种为 '+Object.keys(DEFAULT_PROFILES).join('、'));
 const comparison=compare(stats,selected);
 const warnings=[];
 if(stats.length<180) warnings.push({level:'info',code:'SHORT_EXCERPT',message:'原文较短，统计易受波动影响；建议整篇检查，片段不宜按篇幅区间验收。'});
 else {
   if(selected==='党建短材料' && stats.h1>=3 && stats.length<1900) warnings.push({level:'P0',code:'FAMILY_CONFLICT',message:'短篇基层材料出现多层一级编号，可能将党建短文错误写成长篇工作材料。请复核文体定位。'});
   if(selected!=='党建短材料' && stats.length<1300 && stats.h1===0 && stats.paragraphs>=3) warnings.push({level:'P0',code:'FAMILY_CONFLICT',message:'该文体通常需要完整层级，但文章是短篇无一级编号结构。建议复核是否应归为党建短材料。'});
   if(!comparison.compare.h1.within) warnings.push({level:'P1',code:'HEADINGS',message:'一级编号结构与所选文体的编辑参考区间不同。先核对篇章意图，勿机械补标题。'});
   if(!comparison.compare.length.within) warnings.push({level:'P2',code:'LENGTH',message:'文字量与当前编辑参考区间不同；用户指定篇幅优先。'});
   if(!comparison.compare.sentence.within) warnings.push({level:'P2',code:'RHYTHM',message:'平均句长偏离提醒区间，可人工检查句子节奏。'});
   if(!comparison.compare.dunhaoPerK.within) warnings.push({level:'P2',code:'PARALLEL',message:'并列顿号使用量偏离提醒区间；应以逻辑清晰为先。'});
 }
 if(stats.placeholders) warnings.push({level:'P0',code:'PLACEHOLDERS',message:'存在 '+stats.placeholders+' 处【待补/待核对】，正式报送前必须处理。'});
 if(stats.filler>=3) warnings.push({level:'P2',code:'FORMULAIC',message:'检测到 '+stats.filler+' 处常见套话词组，请核查各处是否承载可执行信息；不能据此断定由AI生成。'});
 if(stats.dash>2) warnings.push({level:'P2',code:'DASH',message:'破折号使用较多，考虑是否在做不必要的修辞停顿。'});
 return {engine:'AIBOT-Gongwen-Audit-v1',method:'independent-editorial-heuristics',selectedGenre:selected,metrics:stats,comparison,genreMatch:ranking,warnings,
   note:'数值提醒不代表公文质量评分；未进行事实、法规、保密或来源有效性验证。'};
}
export {DEFAULT_PROFILES,METRICS,calculate,compare,match,analyze};
