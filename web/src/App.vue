 <script setup>
import { providers } from './providers.js'
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import {
  Activity, ArrowRight, ArrowUpRight, Bot, BrainCircuit, Check, ChevronDown,
  CircleCheck, Clock3, Cpu, Database, ExternalLink, KeyRound, LayoutDashboard,
  LoaderCircle, Menu, MessageCircle, MessageSquareText, MoreHorizontal, PanelLeftClose,
  Plus, Puzzle, RefreshCw, Search, Send, Settings2, ShieldCheck, Sparkles,
  SquarePen, Terminal, Trash2, Users, Workflow, X, Zap
} from 'lucide-vue-next'

const activePage = ref('home')
const models = ref([])
const agents = ref([])
const conversations = ref([])
const messages = ref([])
const selectedAgentId = ref('')
const conversationId = ref(null)
const status = ref({ status: '正在连接', version: '0.3.0', javaVersion: '—' })
const loading = ref(true)
const chatLoading = ref(false)
const chatInput = ref('')
const mobileMenu = ref(false)
const chatScroll = ref(null)
const toast = ref('')
let toastTimer

const extensions=ref([]),selectedSkillIds=ref([]),marketTab=ref('skill'),marketSearch=ref(''),providerSearch=ref(''),showAdvanced=ref(false),uploadInput=ref(null)
const connections=ref([]),mcpResults=ref({}),mcpBusy=ref('')
const toolInputs=reactive({}),toolOutputs=reactive({})
const mcpDraft=reactive({name:'',url:'',token:''})
const marketItems=computed(()=>extensions.value.filter(x=>x.kind===marketTab.value&&(x.name+x.description).includes(marketSearch.value)))
const shownProviders=computed(()=>providers.filter(x=>(x.name+x.group+x.desc).toLowerCase().includes(providerSearch.value.toLowerCase())))
async function refreshExtensions(){try{extensions.value=await api('/api/v1/extensions');connections.value=await api('/api/v1/mcp')}catch(e){notify(e.message)}}
async function importExtension(event){
  const file=event.target.files?.[0];if(!file)return
  try{const body=new FormData();body.append('file',file);body.append('kind',marketTab.value);const r=await fetch('/api/v1/extensions/import',{method:'POST',body});const data=await r.json();if(!r.ok)throw new Error(data.message||'导入失败');await refreshExtensions();notify('已导入：'+data.name+'（文本指令）')}catch(e){notify(e.message)}finally{event.target.value=''}
}
async function removeExtension(item){if(!confirm('删除扩展「'+item.name+'」？'))return;try{await api('/api/v1/extensions/'+item.id,{method:'DELETE'});selectedSkillIds.value=selectedSkillIds.value.filter(id=>id!==item.id);await refreshExtensions()}catch(e){notify(e.message)}}
function useExtension(item){if(item.kind==='expert'){resetAgentDraft();agentDraft.name=item.name;agentDraft.description=item.description;agentDraft.systemPrompt=item.instructions}else{if(!selectedSkillIds.value.includes(item.id)){if(selectedSkillIds.value.length>=5){notify('最多选择五个技能');return}selectedSkillIds.value.push(item.id)}go('chat');notify('已选择技能，下次发送时生效')}}
async function saveMcp(){try{await api('/api/v1/mcp',{method:'POST',body:JSON.stringify(mcpDraft)});Object.assign(mcpDraft,{name:'',url:'',token:''});await refreshExtensions();notify('连接器已保存')}catch(e){notify(e.message)}}
async function discoverMcp(item){mcpBusy.value=item.id;try{const data=await api('/api/v1/mcp/'+item.id+'/discover',{method:'POST',body:'{}'});mcpResults.value={...mcpResults.value,[item.id]:data.tools||[]};notify('已获取工具列表')}catch(e){notify(e.message)}finally{mcpBusy.value=''}}
async function callMcp(item,tool){
  const key=item.id+'/'+tool.name
  if(!item.builtin&&!confirm('将参数发送给外部 MCP 工具「'+tool.name+'」并执行？工具可能修改外部数据，请确认权限及影响。'))return
  try{const args=JSON.parse(toolInputs[key]||'{}');mcpBusy.value=item.id;const data=await api('/api/v1/mcp/'+item.id+'/call',{method:'POST',body:JSON.stringify({name:tool.name,arguments:args})});toolOutputs[key]=JSON.stringify(data,null,2);notify(data.isError?'工具返回错误':'工具执行完成')}catch(e){notify(e.message)}finally{mcpBusy.value=''}
}
async function deleteMcp(item){if(!confirm('删除连接器「'+item.name+'」？'))return;try{await api('/api/v1/mcp/'+item.id,{method:'DELETE'});await refreshExtensions()}catch(e){notify(e.message)}}
function applyProvider(p){resetModelDraft();Object.assign(modelDraft,{name:p.name,provider:p.name,baseUrl:p.url,model:p.model});showAdvanced.value=false}
const modelOptions=ref([]), modelDiscovering=ref(false)
const modelModal = ref(false)
const agentModal = ref(false)
const editingModelId = ref(null)
const editingAgentId = ref(null)
const testingModelId = ref(null)
const modelDraft = reactive({
  name: '默认模型', provider: 'OpenAI 兼容接口',
  baseUrl: 'https://api.openai.com/v1', model: 'gpt-4o-mini',
  apiKey: '', temperature: 0.7, maxTokens: 4096, enabled: true
})
const agentDraft = reactive({
  name: '', description: '', avatar: '✦', modelProfileId: '', systemPrompt: ''
})

const navigation = [
  { id: 'home', label: '工作台', icon: LayoutDashboard, group: '工作空间' },
  { id: 'chat', label: '对话中心', icon: MessageSquareText, group: '工作空间' },
  { id: 'agents', label: '智能体', icon: Bot, group: '构建与管理' },
  { id: 'models', label: '模型中心', icon: Cpu, group: '构建与管理' },
  { id: 'tasks', label: '工作任务', icon: Workflow, group: '构建与管理' },
  { id: 'tools', label: '专家与技能商店', icon: Puzzle, group: '构建与管理' },
  { id: 'settings', label: '系统设置', icon: Settings2, group: '系统' }
]
const pageTitle = computed(() => navigation.find(item => item.id === activePage.value)?.label || '工作台')
const selectedAgent = computed(() => agents.value.find(item => item.id === selectedAgentId.value) || null)
const activeModelCount = computed(() => models.value.filter(item => item.enabled).length)
const agentModelName = id => models.value.find(item => item.id === id)?.model || '尚未配置模型'

function notify(message) {
  toast.value = message
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => { toast.value = '' }, 2800)
}
async function api(path, options = {}) {
  const response = await fetch(path, {
    ...options,
    headers: { 'Content-Type': 'application/json', ...(options.headers || {}) }
  })
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `请求失败（${response.status}）`)
  return data
}
async function loadAll() {
  loading.value = true
  try {
    const [system, modelData, agentData, conversationData] = await Promise.all([
      api('/api/v1/system/status'), api('/api/v1/models'),
      api('/api/v1/agents'), api('/api/v1/conversations?limit=30')
    ])
    status.value = system
    models.value = modelData
    agents.value = agentData
    conversations.value = conversationData
    if (!selectedAgentId.value && agents.value.length) selectedAgentId.value = agents.value[0].id
  } catch (error) {
    status.value.status = '服务未连接'
    notify(error.message || '暂时无法连接本地服务')
  } finally { loading.value = false }
}
function handleTrayNavigation(event){if(event.detail==='settings')go('settings')}
function go(page) { activePage.value = page; mobileMenu.value = false }
function startChat(agentId = selectedAgentId.value) {
  if (!agents.value.length) { go('agents'); notify('先创建一个智能体，再开始对话'); return }
  selectedAgentId.value = agentId || agents.value[0].id
  conversationId.value = null
  messages.value = []
  go('chat')
}
function newConversation() { conversationId.value = null; messages.value = []; chatInput.value = '' }
async function loadConversation(item) {
  try {
    const history = await api(`/api/v1/conversations/${item.id}/messages`)
    conversationId.value = item.id
    selectedAgentId.value = item.agentId
    messages.value = history.map(message => ({ role: message.role, content: message.content }))
    go('chat')
    await scrollChat()
  } catch (error) { notify(error.message) }
}
async function scrollChat() {
  await nextTick()
  if (chatScroll.value) chatScroll.value.scrollTop = chatScroll.value.scrollHeight
}
async function sendMessage() {
  const text = chatInput.value.trim()
  if (!text || chatLoading.value) return
  if (!selectedAgent.value) { notify('请先创建并选择一个智能体'); go('agents'); return }
  if (!selectedAgent.value.modelProfileId) { notify('当前智能体尚未配置模型'); go('agents'); return }
  chatInput.value = ''
  messages.value.push({ role: 'user', content: text })
  const assistant = reactive({ role: 'assistant', content: '' })
  messages.value.push(assistant)
  chatLoading.value = true
  await scrollChat()
  try {
    const response = await fetch('/api/v1/chat/stream', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Accept': 'text/event-stream' },
      body: JSON.stringify({ agentId: selectedAgent.value.id, conversationId: conversationId.value, message: text, skillIds: selectedSkillIds.value })
    })
    if (!response.ok) {
      const error = await response.json().catch(() => ({}))
      throw new Error(error.message || `请求失败（${response.status}）`)
    }
    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    const handleBlock = block => {
      let eventName = 'message'
      const dataLines = []
      block.split(/\r?\n/).forEach(line => {
        if (line.startsWith('event:')) eventName = line.slice(6).trim()
        if (line.startsWith('data:')) dataLines.push(line.slice(5).trimStart())
      })
      const data = dataLines.join('\n')
      if (!data) return
      if (eventName === 'meta') conversationId.value = JSON.parse(data).conversationId
      else if (eventName === 'delta') { assistant.content += data; scrollChat() }
      else if (eventName === 'error') throw new Error(JSON.parse(data).message || '模型调用失败')
      else if (eventName === 'done') {
        const payload = JSON.parse(data)
        conversationId.value = payload.conversationId
        if (!assistant.content && payload.message) assistant.content = payload.message
      }
    }
    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      let boundary
      while ((boundary = buffer.indexOf('\n\n')) >= 0) {
        const block = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + 2)
        handleBlock(block)
      }
    }
    if (buffer.trim()) handleBlock(buffer)
    if (!assistant.content) assistant.content = '模型没有返回文本内容。'
    await loadConversations()
  } catch (error) {
    assistant.content = assistant.content || `请求失败：${error.message}`
    notify(error.message)
  } finally { chatLoading.value = false; await scrollChat() }
}
async function loadConversations() { conversations.value = await api('/api/v1/conversations?limit=30') }
function resetModelDraft(model = null) {
  modelOptions.value=[]
  showAdvanced.value = !!model
  editingModelId.value = model?.id || null
  Object.assign(modelDraft, {
    name: model?.name || '默认模型', provider: model?.provider || 'OpenAI 兼容接口',
    baseUrl: model?.baseUrl || 'https://api.openai.com/v1', model: model?.model || 'gpt-4o-mini',
    apiKey: '', temperature: model?.temperature ?? 0.7, maxTokens: model?.maxTokens ?? 4096,
    enabled: model?.enabled ?? true
  })
  modelModal.value = true
}
async function fetchProviderModels(){
  if(!modelDraft.baseUrl){notify('请先填写 API 地址');return}
  modelDiscovering.value=true
  try{const result=await api('/api/v1/models/discover',{method:'POST',body:JSON.stringify({baseUrl:modelDraft.baseUrl,apiKey:modelDraft.apiKey,id:editingModelId.value})});modelOptions.value=result.models||[];if(!modelDraft.model&&modelOptions.value.length)modelDraft.model=modelOptions.value[0];notify(modelOptions.value.length?'获取到 '+modelOptions.value.length+' 个模型':'厂商未返回模型，请手动填写')}
  catch(e){notify(e.message)}finally{modelDiscovering.value=false}
}
async function saveModel() {
  try {
    const payload = { ...modelDraft, id: editingModelId.value }
    await api(editingModelId.value ? `/api/v1/models/${editingModelId.value}` : '/api/v1/models', {
      method: editingModelId.value ? 'PUT' : 'POST', body: JSON.stringify(payload)
    })
    modelModal.value = false
    await loadAll()
    notify('模型配置已保存')
  } catch (error) { notify(error.message) }
}
async function testModel(model) {
  testingModelId.value = model.id
  try {
    const result = await api(`/api/v1/models/${model.id}/test`, { method: 'POST', body: '{}' })
    notify(result.reply ? `连接成功：${result.reply}` : '模型连接成功')
  } catch (error) { notify(error.message) }
  finally { testingModelId.value = null }
}
async function deleteModel(model) {
  if (!confirm(`确定删除模型配置「${model.name}」吗？`)) return
  try { await api(`/api/v1/models/${model.id}`, { method: 'DELETE' }); await loadAll(); notify('模型配置已删除') }
  catch (error) { notify(error.message) }
}
function resetAgentDraft(agent = null) {
  editingAgentId.value = agent?.id || null
  Object.assign(agentDraft, {
    name: agent?.name || '', description: agent?.description || '', avatar: agent?.avatar || '✦',
    modelProfileId: agent?.modelProfileId || models.value[0]?.id || '',
    systemPrompt: agent?.systemPrompt || '你是 AIBOT Agent 平台中的智能助理。请使用中文回答，先理解用户目标，再给出准确、可执行的结果。遇到不确定的信息要明确说明，不要编造。'
  })
  agentModal.value = true
}
async function saveAgent() {
  try {
    const payload = { ...agentDraft, id: editingAgentId.value }
    await api(editingAgentId.value ? `/api/v1/agents/${editingAgentId.value}` : '/api/v1/agents', {
      method: editingAgentId.value ? 'PUT' : 'POST', body: JSON.stringify(payload)
    })
    agentModal.value = false
    await loadAll()
    notify('智能体已保存')
  } catch (error) { notify(error.message) }
}
async function deleteAgent(agent) {
  if (!confirm(`确定删除智能体「${agent.name}」吗？`)) return
  try {
    await api(`/api/v1/agents/${agent.id}`, { method: 'DELETE' })
    if (selectedAgentId.value === agent.id) selectedAgentId.value = ''
    await loadAll()
    notify('智能体已删除')
  } catch (error) { notify(error.message) }
}
function formatTime(value) {
  if (!value) return '刚刚'
  const date = new Date(value.replace(' ', 'T') + (value.includes('Z') ? '' : 'Z'))
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}
onMounted(() => {loadAll();refreshExtensions();window.addEventListener('aibot:navigate',handleTrayNavigation)})
</script>

<template>
  <div class="app-shell">
    <aside class="sidebar" :class="{ 'sidebar-open': mobileMenu }">
      <div class="brand">
        <div class="brand-mark"><span></span><span></span><span></span></div>
        <div class="brand-copy"><strong>AIBOT</strong><small>智能体运行平台</small></div>
        <button class="icon-button sidebar-close" @click="mobileMenu = false"><X :size="18" /></button>
      </div>
      <button class="workspace-switch">
        <div class="workspace-avatar">A</div>
        <div class="workspace-copy"><strong>个人工作空间</strong><small>本地运行环境</small></div>
        <ChevronDown :size="15" />
      </button>
      <div v-for="group in ['工作空间', '构建与管理', '系统']" :key="group" class="nav-group">
        <div class="nav-label">{{ group }}</div>
        <button v-for="item in navigation.filter(x => x.group === group)" :key="item.id"
          class="nav-item" :class="{ active: activePage === item.id }" @click="go(item.id)">
          <component :is="item.icon" :size="18" :stroke-width="1.8" />
          <span>{{ item.label }}</span>
          <span v-if="item.id === 'chat' && chatLoading" class="nav-live"></span>
        </button>
      </div>
      <div class="sidebar-spacer"></div>
      <div class="sidebar-status">
        <div class="status-line"><span class="status-dot" :class="{ online: status.status === '运行正常' }"></span><span>{{ status.status }}</span><span class="status-version">V{{ status.version }}</span></div>
        <div class="status-foot"><ShieldCheck :size="13" /> 本地数据 · 独立存储</div>
      </div>
      <div class="sidebar-user"><div class="user-avatar">我</div><div class="user-copy"><strong>本地用户</strong><small>个人版</small></div><MoreHorizontal :size="18" /></div>
    </aside>

    <main class="main-area">
      <header class="topbar">
        <div class="topbar-left">
          <button class="icon-button mobile-menu" @click="mobileMenu = true"><Menu :size="19" /></button>
          <div class="breadcrumb">AIBOT <span>/</span> <strong>{{ pageTitle }}</strong></div>
        </div>
        <div class="topbar-actions">
          <div class="runtime-pill"><span class="status-dot" :class="{ online: status.status === '运行正常' }"></span>{{ status.status }}</div>
          <button class="icon-button" title="刷新数据" @click="loadAll"><RefreshCw :size="17" /></button>
          <button class="top-avatar">我</button>
        </div>
      </header>

      <div class="page-content">
        <section v-if="activePage === 'home'" class="page-section new-home">
  <div class="home-intro"><div class="home-orb"><Sparkles :size="32"/></div><h1>今天，想完成什么？</h1><p>连接你的模型与专业能力，开启新的工作。</p></div>
  <div class="home-composer"><textarea v-model="chatInput" rows="3" placeholder="描述你想完成的工作……"></textarea><div class="home-composer-bottom"><button class="secondary-button" @click="go('tools')"><Puzzle :size="17"/> 选择专家与技能</button><button class="primary-button" @click="startChat()"><ArrowRight :size="18"/> 开始对话</button></div></div>
  <div class="home-shortcuts"><button @click="go('models')"><Cpu :size="23"/><strong>连接模型</strong><span>选择厂商，填写密钥</span></button><button @click="go('agents')"><Bot :size="23"/><strong>创建专家</strong><span>配置专属智能体</span></button><button @click="go('tools')"><Puzzle :size="23"/><strong>探索技能</strong><span>内置及本地扩展</span></button></div>
  <div class="section-title-row"><h3>最近对话</h3><button class="text-button" @click="go('chat')">全部会话 <ArrowRight :size="14"/></button></div>
  <div class="panel-card home-recent"><button v-for="item in conversations.slice(0,5)" :key="item.id" class="recent-item" @click="loadConversation(item)"><MessageSquareText :size="17"/><div class="recent-copy"><strong>{{item.title}}</strong><small>{{formatTime(item.updatedAt)}}</small></div><ArrowUpRight :size="16"/></button><p v-if="!conversations.length">还没有历史会话</p></div>
</section>
<section v-else-if="activePage === 'models'" class="page-section">
          <div class="page-heading compact-heading"><div><div class="eyebrow">模型服务</div><h1>模型中心</h1><p>统一管理模型 API 配置，支持 OpenAI 兼容接口及自定义服务地址。</p></div><button class="primary-button" @click="resetModelDraft()"><Plus :size="17" /> 添加模型</button></div>
          <div class="info-banner"><ShieldCheck :size="18" /><div><strong>密钥本地加密保存</strong><span>API 密钥使用 AES-GCM 加密后存储在本机，不会在模型列表中显示。</span></div></div>
          <div class="section-title-row"><h3>模型厂商</h3><input class="search-field" v-model="providerSearch" placeholder="搜索厂商"/></div><div class="provider-grid"><button v-for="p in shownProviders" :key="p.name" class="provider-card" @click="applyProvider(p)"><div class="provider-mark">{{p.name.slice(0,1)}}</div><div><strong>{{p.name}}</strong><small>{{p.desc}}</small></div><Plus :size="17"/></button></div><div class="section-title-row"><h3>我的模型配置</h3></div><div v-if="models.length" class="model-grid">
            <article v-for="model in models" :key="model.id" class="model-card">
              <div class="model-card-top"><div class="model-logo"><Cpu :size="21" /></div><span class="model-state" :class="{ disabled: !model.enabled }"><i></i>{{ model.enabled ? '已启用' : '已停用' }}</span><button class="icon-button" @click="resetModelDraft(model)"><MoreHorizontal :size="18" /></button></div>
              <div class="model-name">{{ model.name }}</div><div class="model-id">{{ model.model }}</div>
              <div class="model-meta"><span>{{ model.provider }}</span><span><KeyRound :size="13" /> {{ model.apiKeyConfigured ? '密钥已配置' : '未配置密钥' }}</span></div>
              <div class="model-url">{{ model.baseUrl }}</div>
              <div class="model-card-actions"><button class="secondary-button" :disabled="testingModelId === model.id" @click="testModel(model)"><LoaderCircle v-if="testingModelId === model.id" class="spin" :size="15" /><Activity v-else :size="15" /> 测试连接</button><button class="secondary-button" @click="resetModelDraft(model)">编辑配置</button><button class="icon-button danger-icon" @click="deleteModel(model)"><Trash2 :size="16" /></button></div>
            </article>
          </div>
          <div v-else class="empty-state large-empty"><div class="empty-illustration"><Cpu :size="34" /></div><h3>还没有配置模型</h3><p>添加一个模型服务，之后就可以为智能体分配大模型。</p><button class="primary-button" @click="resetModelDraft()"><Plus :size="16" /> 添加第一个模型</button></div>
        </section>

        <section v-else-if="activePage === 'agents'" class="page-section">
          <div class="page-heading compact-heading"><div><div class="eyebrow">智能体管理</div><h1>智能体</h1><p>为不同任务创建专属助手，定义角色、行为和默认模型。</p></div><button class="primary-button" @click="resetAgentDraft()"><Plus :size="17" /> 创建智能体</button></div>
          <div v-if="agents.length" class="agent-grid">
            <article v-for="agent in agents" :key="agent.id" class="agent-card">
              <div class="agent-card-top"><div class="agent-avatar">{{ agent.avatar || '✦' }}</div><button class="icon-button" @click="resetAgentDraft(agent)"><MoreHorizontal :size="18" /></button></div>
              <h3>{{ agent.name }}</h3><p>{{ agent.description || '还没有填写简介' }}</p>
              <div class="agent-model"><Cpu :size="14" /><span>{{ agentModelName(agent.modelProfileId) }}</span></div>
              <div class="agent-prompt">{{ agent.systemPrompt }}</div>
              <div class="agent-actions"><button class="secondary-button" @click="startChat(agent.id)"><MessageCircle :size="15" /> 开始对话</button><button class="secondary-button" @click="resetAgentDraft(agent)">编辑</button><button class="icon-button danger-icon" @click="deleteAgent(agent)"><Trash2 :size="16" /></button></div>
            </article>
          </div>
          <div v-else class="empty-state large-empty"><div class="empty-illustration"><Bot :size="34" /></div><h3>创建你的第一个智能体</h3><p>给它一个名字、角色指令和默认模型，它就可以开始工作。</p><button class="primary-button" @click="resetAgentDraft()"><Plus :size="16" /> 创建智能体</button></div>
        </section>

        <section v-else-if="activePage === 'chat'" class="chat-layout">
          <aside class="conversation-sidebar">
            <div class="conversation-heading"><div><strong>对话</strong><small>你的智能工作区</small></div><button class="square-button" @click="newConversation" title="新建对话"><SquarePen :size="17" /></button></div>
            <button class="new-chat-button" @click="newConversation"><Plus :size="16" /> 新建对话</button>
            <div class="conversation-label">最近会话</div>
            <div class="conversation-scroll">
              <button v-for="item in conversations" :key="item.id" class="conversation-item" :class="{ selected: conversationId === item.id }" @click="loadConversation(item)"><MessageSquareText :size="15" /><span>{{ item.title }}</span></button>
              <div v-if="!conversations.length" class="conversation-empty">暂无历史会话</div>
            </div>
            <div class="chat-agent-picker"><div class="conversation-label">当前智能体</div><select v-model="selectedAgentId" class="agent-select"><option value="" disabled>选择智能体</option><option v-for="agent in agents" :key="agent.id" :value="agent.id">{{ agent.name }}</option></select><button class="manage-agent-link" @click="go('agents')">管理智能体 <ArrowUpRight :size="13" /></button></div>
          </aside>
          <div class="chat-main">
            <div class="chat-topline"><div class="chat-agent-title"><div class="mini-agent-avatar">{{ selectedAgent?.avatar || '✦' }}</div><div><strong>{{ selectedAgent?.name || '选择一个智能体' }}</strong><small>{{ selectedAgent ? agentModelName(selectedAgent.modelProfileId) : '先创建智能体，再开始对话' }}</small></div></div><div class="chat-top-actions"><span class="secure-label"><ShieldCheck :size="14" /> 本地会话</span><button class="icon-button" @click="newConversation"><SquarePen :size="17" /></button></div></div>
            <div ref="chatScroll" class="chat-messages">
              <div v-if="!messages.length" class="chat-welcome"><div class="welcome-mark"><Sparkles :size="28" /></div><h2>{{ selectedAgent ? '有什么可以帮你？' : '先选择一个智能体' }}</h2><p>{{ selectedAgent ? '描述你要完成的工作，智能体会根据角色指令和模型配置进行回答。' : '创建智能体并为它配置模型，就可以开始对话。' }}</p>
                <div v-if="selectedAgent" class="suggestion-grid"><button @click="chatInput = '帮我梳理一个完整的项目实施方案'">梳理项目实施方案 <ArrowUpRight :size="14" /></button><button @click="chatInput = '帮我分析这个问题，并给出可执行的解决步骤'">分析问题并给出步骤 <ArrowUpRight :size="14" /></button><button @click="chatInput = '把我的想法整理成一份清晰的执行计划'">整理执行计划 <ArrowUpRight :size="14" /></button></div>
              </div>
              <div v-for="(message, index) in messages" :key="index" class="message-row" :class="message.role"><div class="message-avatar">{{ message.role === 'user' ? '我' : (selectedAgent?.avatar || '✦') }}</div><div class="message-body"><div class="message-author">{{ message.role === 'user' ? '我' : (selectedAgent?.name || '智能体') }}</div><div class="message-content">{{ message.content }}<span v-if="message.role === 'assistant' && chatLoading && index === messages.length - 1" class="typing-cursor"></span></div></div></div>
              <div v-if="chatLoading && messages[messages.length - 1]?.role !== 'assistant'" class="thinking-line"><LoaderCircle class="spin" :size="15" /> 正在思考...</div>
            </div>
            <div class="chat-composer-wrap"><div class="composer-box"><textarea v-model="chatInput" rows="1" placeholder="输入你想完成的任务…（Enter 发送，Shift + Enter 换行）" @keydown.enter.exact.prevent="sendMessage"></textarea><div v-if="selectedSkillIds.length" class="selected-skills"><button v-for="id in selectedSkillIds" :key="id" @click="selectedSkillIds=selectedSkillIds.filter(x=>x!==id)">{{extensions.find(x=>x.id===id)?.name||'技能'}} <X :size="12"/></button></div><div class="composer-bottom"><div class="composer-hints"><button class="text-button" @click="go('tools')"><Puzzle :size="15"/> 选择技能</button><span><ShieldCheck :size="13" /> 内容保存在本机</span><span>模型回答可能存在误差</span></div><button class="send-button" :disabled="!chatInput.trim() || chatLoading || !selectedAgent" @click="sendMessage"><Send :size="16" /> 发送</button></div></div><div class="composer-disclaimer">AIBOT Agent · 智能体运行与协作平台</div></div>
          </div>
        </section>

        <section v-else-if="activePage === 'tasks'" class="page-section">
          <div class="page-heading compact-heading"><div><div class="eyebrow">执行监控</div><h1>任务中心</h1><p>统一查看任务执行、运行状态与过程记录。</p></div><span class="planned-badge">开发中</span></div>
          <div class="roadmap-panel"><div class="roadmap-icon"><Workflow :size="28" /></div><h2>持久化任务引擎正在构建</h2><p>下一阶段将接入任务契约、执行队列、Worker 租约、心跳、检查点、失败重试和断点恢复。</p><div class="roadmap-steps"><div class="roadmap-step done"><Check :size="15" /><span>任务状态模型</span><small>已完成</small></div><div class="roadmap-step"><Clock3 :size="15" /><span>Worker 与断点恢复</span><small>开发中</small></div><div class="roadmap-step"><ShieldCheck :size="15" /><span>审批与执行审计</span><small>计划中</small></div></div></div>
        </section>

        <section v-else-if="activePage === 'tools'" class="page-section">
<div class="page-heading"><div><h1>专家与技能商店</h1><p>发现专业能力，导入自己的扩展，连接外部工具。</p></div></div>
<div class="market-toolbar"><div class="segmented-tabs"><button v-for="tab in [{id:'skill',name:'技能'},{id:'expert',name:'专家'},{id:'mcp',name:'MCP 连接器'}]" :key="tab.id" :class="{chosen:marketTab===tab.id}" @click="marketTab=tab.id">{{tab.name}}</button></div><input v-if="marketTab!=='mcp'" v-model="marketSearch" class="search-field" placeholder="搜索扩展"/><button v-if="marketTab!=='mcp'" class="primary-button" @click="uploadInput.click()"><Plus :size="16"/> 导入 ZIP</button><input ref="uploadInput" type="file" accept=".zip" hidden @change="importExtension"/></div>
<div v-if="marketTab!=='mcp'" class="market-grid"><article v-for="item in marketItems" :key="item.id" class="market-card"><div class="market-icon"><component :is="item.kind==='expert'?Bot:Puzzle" :size="25"/></div><span class="market-source">{{item.source}}</span><h3>{{item.name}}</h3><p>{{item.description}}</p><details><summary>查看指令</summary><pre>{{item.instructions}}</pre></details><div class="market-actions"><button class="secondary-button" @click="useExtension(item)">{{item.kind==='expert'?'创建为我的专家':'用于对话'}}</button><button v-if="item.source==='本地导入'" class="icon-button danger-icon" @click="removeExtension(item)"><Trash2 :size="16"/></button></div></article><p v-if="!marketItems.length">没有匹配的扩展</p></div>
<div v-else class="mcp-area"><div class="panel-card"><h3>添加远程 MCP 连接器</h3><p>支持 Streamable HTTP 传统握手、Bearer Token 与工具发现。内置工具可直接使用；外部工具必须手动确认执行。</p><form class="modal-form" @submit.prevent="saveMcp"><label>名称<input v-model="mcpDraft.name" required placeholder="例如：我的文档服务"/></label><label>服务地址<input v-model="mcpDraft.url" required placeholder="https://example.com/mcp"/></label><label>Token（可选）<input v-model="mcpDraft.token" type="password" autocomplete="new-password"/></label><button class="primary-button" type="submit">保存连接器</button></form></div><article v-for="item in connections" :key="item.id" class="panel-card"><h3>{{item.name}}</h3><p>{{item.url}}</p><button class="secondary-button" :disabled="!!mcpBusy" @click="discoverMcp(item)">{{mcpBusy===item.id?'连接中…':'连接并获取工具'}}</button><button v-if="!item.builtin" class="icon-button danger-icon" @click="deleteMcp(item)"><Trash2 :size="16"/></button><div v-if="mcpResults[item.id]"><p v-if="!mcpResults[item.id].length">服务没有返回工具</p><details v-for="tool in mcpResults[item.id]" :key="tool.name"><summary>{{tool.name}}</summary><p>{{tool.description}}</p><pre>{{JSON.stringify(tool.inputSchema,null,2)}}</pre><label class="tool-arg">JSON 参数<textarea v-model="toolInputs[item.id+'/'+tool.name]" rows="3" placeholder='{"text":"示例"}'></textarea></label><button class="secondary-button" :disabled="!!mcpBusy" @click="callMcp(item,tool)">执行工具</button><pre v-if="toolOutputs[item.id+'/'+tool.name]">{{toolOutputs[item.id+'/'+tool.name]}}</pre><button v-if="toolOutputs[item.id+'/'+tool.name]" class="text-button" @click="chatInput=toolOutputs[item.id+'/'+tool.name];go('chat')">将结果带入对话</button></details></div></article></div>
<p class="market-note">导入仅提取文本指令，不运行压缩包脚本或自动加载依赖；请在使用前查看指令。内置技能是文本工作方法，不代表已具备文件生成或浏览器执行能力。</p>
</section>
<section v-else-if="activePage === 'settings'" class="page-section">
          <div class="page-heading compact-heading"><div><div class="eyebrow">应用设置</div><h1>系统设置</h1><p>查看本地运行环境与数据存储信息。</p></div></div>
          <div class="settings-layout"><div class="settings-nav"><div class="settings-nav-item active"><Settings2 :size="17" /> 常规设置</div><div class="settings-nav-item"><ShieldCheck :size="17" /> 安全与隐私</div><div class="settings-nav-item"><Database :size="17" /> 数据存储</div></div><div class="settings-content">
            <div class="settings-section"><h3>应用信息</h3><div class="settings-row"><div><strong>应用名称</strong><small>当前桌面应用</small></div><span>AIBOT Agent</span></div><div class="settings-row"><div><strong>应用版本</strong><small>当前运行版本</small></div><span>V{{ status.version }}</span></div><div class="settings-row"><div><strong>运行环境</strong><small>内置 Java 运行时</small></div><span>Java {{ status.javaVersion }}</span></div><div class="settings-row"><div><strong>服务状态</strong><small>本地 API 服务</small></div><span class="setting-status"><i></i>{{ status.status }}</span></div></div>
            <div class="settings-section"><h3>数据与隐私</h3><div class="settings-row"><div><strong>数据存储</strong><small>模型配置、智能体与会话记录</small></div><span>本地 SQLite</span></div><div class="settings-row"><div><strong>密钥保护</strong><small>模型 API 密钥加密存储</small></div><span>AES-256-GCM</span></div><div class="settings-row"><div><strong>网络请求</strong><small>仅在调用模型或连接服务时联网</small></div><span>按需连接</span></div></div>
            <div class="settings-note"><ShieldCheck :size="17" /><span>你的会话记录和配置默认保存在当前 Windows 用户的数据目录中。请勿删除应用数据目录，否则可能丢失本地配置和历史记录。</span></div>
          </div></div>
        </section>
      </div>
    </main>

    <div v-if="modelModal" class="modal-backdrop" @click.self="modelModal = false"><div class="modal-card">
      <div class="modal-header"><div><h2>{{ editingModelId ? '编辑模型配置' : '添加模型配置' }}</h2><p>填写模型服务的连接信息</p></div><button class="icon-button" @click="modelModal = false"><X :size="19" /></button></div>
      <form class="modal-form" @submit.prevent="saveModel">
        <label>模型厂商<select v-model="modelDraft.provider" @change="applyProvider(providers.find(p=>p.name===modelDraft.provider)||{name:modelDraft.provider,url:'',model:''})" :disabled="!!editingModelId"><option v-for="p in providers" :key="p.name">{{p.name}}</option><option>OpenAI 兼容接口</option><option>自定义模型服务</option></select></label>
<label>API 密钥<input v-model="modelDraft.apiKey" type="password" :placeholder="editingModelId?'留空保留原密钥':'粘贴厂商 API Key（本地模型可留空）'" :required="!editingModelId && !['Ollama','LM Studio'].includes(modelDraft.provider)" autocomplete="new-password"/></label>
<label>模型名称<input v-model="modelDraft.model" list="provider-model-options" required placeholder="模型 ID，可按厂商实际权限修改"/><datalist id="provider-model-options"><option v-for="id in modelOptions" :key="id" :value="id"></option></datalist></label><button type="button" class="secondary-button" :disabled="modelDiscovering" @click="fetchProviderModels">{{modelDiscovering?'获取中…':'获取厂商可用模型列表'}}</button>
<button type="button" class="text-button" @click="showAdvanced=!showAdvanced">{{showAdvanced?'收起高级配置':'高级配置 · API 地址、参数'}}</button>
<div v-show="showAdvanced || !modelDraft.baseUrl" class="advanced-fields"><label>配置名称<input v-model="modelDraft.name" required/></label><label>API 地址<input v-model="modelDraft.baseUrl" required placeholder="https://api.openai.com/v1"/></label><div class="form-two"><label>温度<input v-model.number="modelDraft.temperature" type="number" min="0" max="2" step="0.1"/></label><label>最大输出长度<input v-model.number="modelDraft.maxTokens" type="number" min="1" max="131072"/></label></div></div>
<label class="checkbox-label"><input v-model="modelDraft.enabled" type="checkbox" /> 启用此模型配置</label>
        <div class="modal-footer"><button type="button" class="secondary-button" @click="modelModal = false">取消</button><button type="submit" class="primary-button"><Check :size="16" /> 保存配置</button></div>
      </form>
    </div></div>

    <div v-if="agentModal" class="modal-backdrop" @click.self="agentModal = false"><div class="modal-card agent-modal">
      <div class="modal-header"><div><h2>{{ editingAgentId ? '编辑智能体' : '创建智能体' }}</h2><p>定义它的身份、职责和默认模型</p></div><button class="icon-button" @click="agentModal = false"><X :size="19" /></button></div>
      <form class="modal-form" @submit.prevent="saveAgent">
        <label>智能体名称<input v-model="agentDraft.name" required placeholder="例如：项目管理助手" /></label>
        <label>简介<input v-model="agentDraft.description" placeholder="简单描述它擅长处理的工作" /></label>
        <label>默认模型<select v-model="agentDraft.modelProfileId"><option value="">暂不指定</option><option v-for="model in models" :key="model.id" :value="model.id">{{ model.name }} · {{ model.model }}</option></select></label>
        <label>角色指令<textarea v-model="agentDraft.systemPrompt" rows="7" required placeholder="定义智能体的角色、工作方式和回答要求"></textarea><small>角色指令会作为系统消息发送给模型。</small></label>
        <div v-if="!models.length" class="form-warning"><Cpu :size="16" /> 尚未添加模型。可以先保存智能体，再前往模型中心配置。</div>
        <div class="modal-footer"><button type="button" class="secondary-button" @click="agentModal = false">取消</button><button type="submit" class="primary-button"><Check :size="16" /> 保存智能体</button></div>
      </form>
    </div></div>
    <transition name="toast"><div v-if="toast" class="toast-message"><CircleCheck :size="17" /> {{ toast }}</div></transition>
  </div>
</template>
