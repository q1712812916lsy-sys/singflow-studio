import {ref,computed,watch,nextTick,onMounted,onUnmounted} from 'vue'
import {api,upload,content,isActive} from './api'
import type {Project,Performer,Asset,Engine,WorkflowTemplate,Plan,Job,Info,VisualRegion} from './types'

type Target={type:'visual'|'song'|'portrait'|'vocal';performerId?:string}
const colors=['#8b7cf8','#df9c54','#4bab9a','#dc7f9d','#779dd8','#aa8ab6','#9dba65','#d48068']
export function useStudio(){
  const page=ref('studio'),projects=ref<Project[]>([]),project=ref<Project|null>(null),assets=ref<Asset[]>([]),engines=ref<Engine[]>([]),templates=ref<WorkflowTemplate[]>([]),jobs=ref<Job[]>([]),info=ref<Info|null>(null)
  const loading=ref(true),fatal=ref(''),saving=ref(false),dirty=ref(false),savedAt=ref(''),busy=ref(false),toast=ref(''),toastError=ref(false)
  const marking=ref(false);const modal=ref<string|null>(null),selectedRoleId=ref('A'),activeJobId=ref(''),plan=ref<Plan|null>(null),uploadProgress=ref(-1),uploadName=ref(''),waveform=ref<number[]>([]),playing=ref(false)
  const fileInput=ref<HTMLInputElement|null>(null),audioElement=ref<HTMLAudioElement|null>(null),fileTarget=ref<Target>({type:'visual'}),assetSearch=ref('')
  const engineDraft=ref<Engine|null>(null),engineConfig=ref(''),engineTest=ref<{connected:boolean;message:string}|null>(null)
  const templateDraft=ref<WorkflowTemplate|null>(null),templateBody=ref(''),templateConfig=ref(''),resumeId=ref(''),confirmMessage=ref('')
  let confirmAction:(()=>void)|null=null,loadingProject=false,saveTimer:ReturnType<typeof setTimeout>|undefined,pollTimer:ReturnType<typeof setInterval>|undefined,toastTimer:ReturnType<typeof setTimeout>|undefined
  let savingPromise:Promise<void>=Promise.resolve(),submissionKey=crypto.randomUUID(),loadedWaveId=''
  const selectedPerformer=computed(()=>project.value?.performers.find(v=>v.id===selectedRoleId.value)||project.value?.performers[0])
  const song=computed(()=>assets.value.find(a=>a.id===project.value?.songAssetId))
  const visual=computed(()=>assets.value.find(a=>a.id===project.value?.visualAssetId))
  const currentEngine=computed(()=>engines.value.find(e=>e.id===project.value?.engineId))
  const currentTemplate=computed(()=>templates.value.find(t=>t.id===project.value?.templateId))
  const availableTemplates=computed(()=>templates.value.filter(t=>t.engineType===currentEngine.value?.type))
  const selectedJob=computed(()=>jobs.value.find(j=>j.id===activeJobId.value))
  const activeJobs=computed(()=>jobs.value.filter(isActive))
  const doneJobs=computed(()=>jobs.value.filter(j=>j.outputAssetId&&j.status!=='CANCELED'))
  const visibleAssets=computed(()=>assets.value.filter(a=>a.name.toLowerCase().includes(assetSearch.value.toLowerCase())))
  const pickerAssets=computed(()=>visibleAssets.value.filter(a=>fileTarget.value.type==='song'||fileTarget.value.type==='vocal'?a.kind==='audio':fileTarget.value.type==='portrait'?a.kind==='image':a.kind===(project.value?.mode==='VIDEO'?'video':'image')))
  const mediaOnly=computed(()=>currentEngine.value?.type==='LOCAL_RENDER')
  const editingErrors=computed(()=>{
    const p=project.value;if(!p)return []
    const out:string[]=[]
    if(!p.title.trim())out.push('请填写项目名称')
    if(!Number.isFinite(p.duration)||p.duration<4||p.duration>15)out.push('片段长度需为 4–15 秒')
    if(!Number.isFinite(p.songStart)||p.songStart<0)out.push('歌曲起点不能小于 0')
    for(const role of p.performers){
      if(!role.name.trim())out.push('请填写角色名称')
      let last=-1
      for(const seg of [...role.segments].sort((a,b)=>a.start-b.start)){
        if(!Number.isFinite(seg.start)||!Number.isFinite(seg.end)||seg.start<0||seg.end<=seg.start||seg.end>p.duration+0.001||seg.start<last){out.push(`${role.name} 的区间越界或重叠`);break}last=seg.end
      }
    }
    return out
  })
  const nav=[{id:'studio',label:'创作工作台',icon:'Clapperboard'},{id:'projects',label:'项目库',icon:'FolderOpen'},{id:'jobs',label:'任务队列',icon:'ListVideo'},{id:'assets',label:'素材库',icon:'Layers'},{id:'engines',label:'执行端',icon:'Plug'},{id:'templates',label:'工作流模板',icon:'Workflow'}]
  function notify(message:string,error=false){toast.value=message;toastError.value=error;if(toastTimer)clearTimeout(toastTimer);toastTimer=setTimeout(()=>toast.value='',5000)}
  async function protect(action:()=>Promise<unknown>){try{return await action()}catch(e){notify((e as Error).message,true)}}
  async function reload(){
    fatal.value='';loading.value=true
    try{
      const result=await Promise.all([api<Project[]>('/projects'),api<Asset[]>('/assets'),api<Engine[]>('/engines'),api<WorkflowTemplate[]>('/templates'),api<Job[]>('/jobs'),api<Info>('/info')])
      ;[projects.value,assets.value,engines.value,templates.value,jobs.value,info.value]=result
      const last=localStorage.getItem('singflow.project')
      const target=projects.value.find(p=>p.id===last)||projects.value[0]
      if(target)await loadProject(target.id);else await newProject()
    }catch(e){fatal.value=(e as Error).message}finally{loading.value=false}
  }
  async function loadProject(id:string){
    if(project.value&&dirty.value)await saveProject()
    loadingProject=true;if(saveTimer)clearTimeout(saveTimer)
    project.value=normaliseProject(await api<Project>('/projects/'+id));marking.value=false;selectedRoleId.value=project.value.performers[0]?.id||'A';dirty.value=false
    localStorage.setItem('singflow.project',id);submissionKey=crypto.randomUUID();await nextTick();loadingProject=false;page.value='studio';void loadWave()
  }
  async function newProject(){
    if(project.value&&dirty.value)await saveProject()
    const p=await api<Project>('/projects','POST',{title:'未命名演唱项目'})
    normaliseProject(p);projects.value.unshift(p);loadingProject=true;project.value=p;marking.value=false;selectedRoleId.value='A';dirty.value=false;waveform.value=[];loadedWaveId=''
    localStorage.setItem('singflow.project',p.id);submissionKey=crypto.randomUUID();page.value='studio';await nextTick();loadingProject=false
  }
  function saveProject(silent=false):Promise<void>{
    if(!project.value)return Promise.resolve()
    if(editingErrors.value.length){if(!silent)notify(editingErrors.value[0],true);return silent?Promise.resolve():Promise.reject(new Error(editingErrors.value[0]))}
    const snapshot=JSON.parse(JSON.stringify(project.value)) as Project
    savingPromise=savingPromise.catch(()=>{}).then(async()=>{
      saving.value=true
      try{
        const saved=await api<Project>('/projects/'+snapshot.id,'PUT',snapshot)
        const idx=projects.value.findIndex(p=>p.id===saved.id);if(idx>=0)projects.value[idx]=saved
        if(project.value?.id===snapshot.id&&JSON.stringify(project.value)===JSON.stringify(snapshot))dirty.value=false
        savedAt.value=new Date().toLocaleTimeString('zh-CN',{hour:'2-digit',minute:'2-digit'});
      }catch(e){if(!silent)notify((e as Error).message,true);throw e}finally{saving.value=false}
    })
    return savingPromise
  }
  watch(project,()=>{if(loadingProject)return;dirty.value=true;if(saveTimer)clearTimeout(saveTimer);saveTimer=setTimeout(()=>void saveProject(true).catch(()=>{}),1000)},{deep:true})
  watch(()=>project.value?.songAssetId,()=>{if(!loadingProject)void loadWave()})
  async function loadWave(){
    const id=project.value?.songAssetId;if(!id){waveform.value=[];loadedWaveId='';return}if(id===loadedWaveId)return
    loadedWaveId=id;waveform.value=[]
    try{
      const response=await fetch(content(id));const data=await response.arrayBuffer();const ctx=new AudioContext()
      try{const buffer=await ctx.decodeAudioData(data);const samples=buffer.getChannelData(0);const blocks=180,step=Math.max(1,Math.floor(samples.length/blocks));const values=[]
        for(let i=0;i<blocks;i++){let peak=0;for(let j=i*step;j<Math.min((i+1)*step,samples.length);j+=Math.max(1,Math.floor(step/150)))peak=Math.max(peak,Math.abs(samples[j]));values.push(peak)}
        if(project.value?.songAssetId===id)waveform.value=values
      }finally{await ctx.close()}
    }catch{if(project.value?.songAssetId===id)waveform.value=[]}
  }
  function asset(id:string|null|undefined){return assets.value.find(a=>a.id===id)}
  function requestUpload(target:Target){fileTarget.value=target;if(fileInput.value){fileInput.value.accept=target.type==='song'||target.type==='vocal'?'audio/*':target.type==='portrait'?'image/*':project.value?.mode==='VIDEO'?'video/*':'image/*';fileInput.value.value='';fileInput.value.click()}}
  async function receiveFile(event:Event){const f=(event.target as HTMLInputElement).files?.[0];if(f)await uploadFile(f,fileTarget.value)}
  async function uploadFile(file:File,target:Target){
    const projectId=project.value?.id;if(!projectId)return
    const expected=target.type==='song'||target.type==='vocal'?'audio':target.type==='portrait'?'image':project.value?.mode==='VIDEO'?'video':'image'
    if(file.type&&!file.type.startsWith(expected+'/')){notify(`此处需要${expected==='audio'?'音频':expected==='video'?'视频':'图片'}素材`,true);return}
    uploadProgress.value=0;uploadName.value=file.name
    try{const a=await upload(file,n=>uploadProgress.value=n);assets.value.unshift(a);if(project.value?.id===projectId)assignAsset(a,target);notify('素材已上传并完成媒体检查')}
    catch(e){notify((e as Error).message,true)}finally{uploadProgress.value=-1;uploadName.value=''}
  }
  function assignAsset(a:Asset,target:Target){
    const p=project.value;if(!p)return
    if(target.type==='visual'){p.visualAssetId=a.id;marking.value=false;for(const role of p.performers)role.sceneRegion=null}
    if(target.type==='song'){p.songAssetId=a.id;p.songStart=0;if(a.duration>=4)setDuration(Math.min(10,Math.floor(a.duration)))}
    const role=p.performers.find(v=>v.id===target.performerId)
    if(target.type==='portrait'&&role)role.imageAssetId=a.id
    if(target.type==='vocal'&&role){role.vocalAssetId=a.id;role.vocalOffset=0}
  }
  function pickFromLibrary(target:Target){fileTarget.value=target;assetSearch.value='';modal.value='asset'}
  function useAsset(a:Asset){assignAsset(a,fileTarget.value);modal.value=null}
  function setMode(mode:'PHOTO'|'VIDEO'){if(!project.value)return;if(project.value.mode!==mode){project.value.mode=mode;clearVisual()}}
  function normaliseProject(p:Project){p.sceneDirection??={start:'',change:'',end:'',camera:'',lighting:''};for(const role of p.performers){role.sceneRegion??=null;role.expression??='';role.expressionChange??='';role.action??=''}return p}
  function clearVisual(){if(!project.value)return;project.value.visualAssetId=null;marking.value=false;for(const role of project.value.performers)role.sceneRegion=null}
  function startMarking(){if(!visual.value||visual.value.kind!=='image'){notify('请先上传一张共同图片');return}marking.value=!marking.value;if(marking.value)document.getElementById('photo-marker')?.scrollIntoView({behavior:'smooth',block:'center'})}
  function setRegion(id:string,region:VisualRegion){const role=project.value?.performers.find(r=>r.id===id);if(role&&region.assetId===project.value?.visualAssetId)role.sceneRegion=region;marking.value=false}
  function editRegion(field:'x'|'y'|'width'|'height',value:number){const role=selectedPerformer.value;if(!role?.sceneRegion||!Number.isFinite(value))return;const r={...role.sceneRegion,[field]:Math.round(value*100)/10000};if(r.x>=0&&r.y>=0&&r.width>0&&r.height>0&&r.x+r.width<=1.00001&&r.y+r.height<=1.00001)role.sceneRegion=r}
  function setDuration(value:number){
    const p=project.value;if(!p||!Number.isFinite(value)||value<4||value>15)return
    const old=p.duration;p.duration=value
    for(const role of p.performers)role.segments=role.segments.map(s=>({start:s.start,end:Math.abs(s.end-old)<0.01?value:Math.min(s.end,value)})).filter(s=>s.start<s.end)
  }
  function addRole(){const p=project.value;if(!p||p.performers.length>=8)return;const id='ABCDEFGH'.split('').find(x=>!p.performers.some(v=>v.id===x))!;p.performers.push({id,name:`演唱者 ${id}`,color:colors[id.charCodeAt(0)-65],imageAssetId:null,vocalAssetId:null,vocalOffset:0,segments:[{start:0,end:p.duration}],sceneRegion:null,expression:'',expressionChange:'',action:''});selectedRoleId.value=id;if(p.performers.length>1&&p.singingMode==='SOLO')p.singingMode='CHORUS'}
  function removeRole(id:string){if(!project.value||project.value.performers.length===1)return;project.value.performers=project.value.performers.filter(v=>v.id!==id);selectedRoleId.value=project.value.performers[0].id}
  function arrange(mode?:string){const p=project.value;if(!p)return;if(mode)p.singingMode=mode as Project['singingMode'];const count=p.performers.length
    p.performers.forEach((r,i)=>{if(p.singingMode==='TURNS')r.segments=[{start:Math.round(p.duration*i/count*10)/10,end:Math.round(p.duration*(i+1)/count*10)/10}];else if(p.singingMode==='SOLO')r.segments=i===0?[{start:0,end:p.duration}]:[];else r.segments=[{start:0,end:p.duration}]})
  }
  function addSegment(){const r=selectedPerformer.value,p=project.value;if(!r||!p)return;const end=Math.max(0,...r.segments.map(s=>s.end));if(end>=p.duration){notify('当前区间已到片尾，请先缩短现有区间');return}r.segments.push({start:end,end:Math.min(p.duration,end+2)})}
  function chooseEngine(){if(!project.value)return;project.value.templateId=availableTemplates.value[0]?.id||null}
  async function inspectPlan(){
    busy.value=true
    try{await saveProject();plan.value=await api<Plan>(`/projects/${project.value!.id}/plan`);modal.value='plan'}catch(e){notify((e as Error).message,true)}finally{busy.value=false}
  }
  async function previewPrompt(){
    await inspectPlan();if(modal.value==='plan')modal.value='prompt'
  }
  async function submit(){
    if(!plan.value?.executable)return;busy.value=true
    try{const j=await api<Job>('/jobs','POST',{projectId:plan.value!.project.id,idempotencyKey:submissionKey,planFingerprint:plan.value!.fingerprint});if(!jobs.value.some(x=>x.id===j.id))jobs.value.unshift(j);submissionKey=crypto.randomUUID();activeJobId.value=j.id;modal.value='job';page.value='jobs';notify('任务已进入队列，关闭页面后仍可继续查看')}
    catch(e){notify((e as Error).message,true)}finally{busy.value=false}
  }
  function openJob(j:Job){activeJobId.value=j.id;resumeId.value='';modal.value='job'}
  async function jobAction(action:'cancel'|'resume'|'approve'){
    if(!selectedJob.value)return;busy.value=true
    try{const j=await api<Job>(`/jobs/${selectedJob.value.id}/${action}`,'POST',action==='resume'?{remoteTaskId:resumeId.value}:{});const i=jobs.value.findIndex(x=>x.id===j.id);if(i>=0)jobs.value[i]=j;notify(action==='approve'?'作品已确认完成':action==='resume'?'已恢复原任务':'取消状态已更新')}
    catch(e){notify((e as Error).message,true)}finally{busy.value=false}
  }
  function editEngine(e?:Engine){engineDraft.value=e?JSON.parse(JSON.stringify(e)):{id:'',name:'新的执行端',type:'HTTP_API',baseUrl:'',apiKeyEnv:'',enabled:false,config:{healthPath:'/health',uploadPath:'/assets',uploadResultPointer:'/id',submitPath:'/tasks',statusPath:'/tasks/{id}',taskIdPointer:'/id',statusPointer:'/status',outputPointer:'/output/url'}};engineConfig.value=JSON.stringify(engineDraft.value!.config,null,2);engineTest.value=null;modal.value='engine'}
  async function saveEngine(){
    if(!engineDraft.value)return;busy.value=true
    try{const e=await api<Engine>('/engines','POST',{...engineDraft.value,config:JSON.parse(engineConfig.value)});const i=engines.value.findIndex(x=>x.id===e.id);if(i>=0)engines.value[i]=e;else engines.value.push(e);engineDraft.value=e;notify('执行端配置已保存');modal.value=null}
    catch(e){notify((e as Error).message,true)}finally{busy.value=false}
  }
  async function testEngine(e:Engine){busy.value=true;try{engineTest.value=await api(`/engines/${e.id}/test`,'POST',{});notify(engineTest.value!.message,!engineTest.value!.connected)}catch(e){notify((e as Error).message,true)}finally{busy.value=false}}
  function editTemplate(t?:WorkflowTemplate){templateDraft.value=t?JSON.parse(JSON.stringify(t)):{id:'',name:'新的工作流模板',engineType:'COMFYUI',description:'',maxPerformers:1,supportsPhoto:true,supportsVideo:false,supportsIndependentVocals:false,supportsSegments:false,outputKind:'VISUAL',body:{},config:{outputNodeIds:[]},supportsRegionBinding:false,supportsSceneChanges:false,supportsExpressionControl:false};templateBody.value=JSON.stringify(templateDraft.value!.body,null,2);templateConfig.value=JSON.stringify(templateDraft.value!.config,null,2);modal.value='template'}
  async function saveTemplate(){if(!templateDraft.value)return;busy.value=true;try{const t=await api<WorkflowTemplate>('/templates','POST',{...templateDraft.value,body:JSON.parse(templateBody.value),config:JSON.parse(templateConfig.value)});const i=templates.value.findIndex(x=>x.id===t.id);if(i>=0)templates.value[i]=t;else templates.value.push(t);notify('模板版本已保存');modal.value=null}catch(e){notify((e as Error).message,true)}finally{busy.value=false}}
  async function importGraph(event:Event){const f=(event.target as HTMLInputElement).files?.[0];if(!f)return;try{const body=JSON.parse(await f.text());if(body.nodes&&Array.isArray(body.nodes))throw new Error('这是界面工作流 JSON，请从 ComfyUI 导出 API 格式后导入');templateBody.value=JSON.stringify(body,null,2);notify('已导入，请检查输入变量和输出节点')}catch(e){notify((e as Error).message,true)}}
  function confirm(message:string,action:()=>void){confirmMessage.value=message;confirmAction=action;modal.value='confirm'}
  function runConfirm(){modal.value=null;confirmAction?.();confirmAction=null}
  function deleteProject(p:Project){confirm(`删除「${p.title}」的项目记录？本机素材和任务历史仍保留。`,()=>void protect(async()=>{await api('/projects/'+p.id,'DELETE');projects.value=projects.value.filter(x=>x.id!==p.id);if(project.value?.id===p.id){dirty.value=false;project.value=null;if(projects.value[0])await loadProject(projects.value[0].id);else await newProject()}notify('项目记录已删除')}))}
  async function copy(text:string){try{await navigator.clipboard.writeText(text);notify('已复制')}catch{notify('浏览器不允许复制，请手动选择文本',true)}}
  async function toggleAudio(){const a=audioElement.value,p=project.value;if(!a||!p||!p.songAssetId)return;if(!a.paused){a.pause();playing.value=false;return}a.currentTime=p.songStart;try{await a.play();playing.value=true}catch{notify('无法播放此音频，请检查格式',true)}}
  function audioTime(){const a=audioElement.value,p=project.value;if(a&&p&&a.currentTime>=p.songStart+p.duration){a.pause();playing.value=false}}
  function dragSegment(event:PointerEvent,role:Performer,index:number,edge:'move'|'start'|'end'='move'){
    if(event.button!==0||!project.value)return;event.preventDefault();const target=event.currentTarget as HTMLElement;const track=target.closest('.role-track') as HTMLElement;if(!track)return
    const width=track.getBoundingClientRect().width,startX=event.clientX,original={...role.segments[index]},duration=project.value.duration
    const move=(e:PointerEvent)=>{const delta=Math.round((e.clientX-startX)/width*duration*10)/10;const seg=role.segments[index];if(!seg)return
      if(edge==='move'){const length=original.end-original.start;seg.start=Math.max(0,Math.min(duration-length,original.start+delta));seg.end=Math.min(duration,seg.start+length)}
      if(edge==='start')seg.start=Math.max(0,Math.min(original.end-.1,original.start+delta))
      if(edge==='end')seg.end=Math.min(duration,Math.max(original.start+.1,original.end+delta))
      seg.start=Math.round(seg.start*10)/10;seg.end=Math.round(seg.end*10)/10
    }
    const up=()=>{window.removeEventListener('pointermove',move);window.removeEventListener('pointerup',up)}
    window.addEventListener('pointermove',move);window.addEventListener('pointerup',up,{once:true})
  }
  async function poll(){try{jobs.value=await api<Job[]>('/jobs');if(jobs.value.some(j=>j.outputAssetId&&!assets.value.some(a=>a.id===j.outputAssetId)))assets.value=await api<Asset[]>('/assets')}catch{/* Preserve last known task state while the server is unavailable. */}}
  const keydown=(e:KeyboardEvent)=>{if(e.key==='Escape'){modal.value=null;marking.value=false};if((e.ctrlKey||e.metaKey)&&e.key==='s'){e.preventDefault();void saveProject().catch(()=>{})}}
  onMounted(()=>{void reload();pollTimer=setInterval(()=>void poll(),3000);window.addEventListener('keydown',keydown)})
  onUnmounted(()=>{if(pollTimer)clearInterval(pollTimer);if(saveTimer)clearTimeout(saveTimer);if(toastTimer)clearTimeout(toastTimer);window.removeEventListener('keydown',keydown)})
  return {marking,normaliseProject,clearVisual,startMarking,setRegion,editRegion,page,projects,project,assets,engines,templates,jobs,info,loading,fatal,saving,dirty,savedAt,busy,toast,toastError,modal,selectedRoleId,selectedPerformer,activeJobId,selectedJob,plan,uploadProgress,uploadName,waveform,playing,fileTarget,assetSearch,engineDraft,engineConfig,engineTest,templateDraft,templateBody,templateConfig,resumeId,confirmMessage,nav,song,visual,currentEngine,currentTemplate,availableTemplates,activeJobs,doneJobs,visibleAssets,pickerAssets,mediaOnly,editingErrors,notify,protect,reload,loadProject,newProject,saveProject,asset,requestUpload,receiveFile,uploadFile,pickFromLibrary,useAsset,setMode,setDuration,addRole,removeRole,arrange,addSegment,chooseEngine,inspectPlan,previewPrompt,submit,openJob,jobAction,editEngine,saveEngine,testEngine,editTemplate,saveTemplate,importGraph,confirm,runConfirm,deleteProject,copy,toggleAudio,audioTime,dragSegment,bindFileInput:(el:unknown)=>fileInput.value=el as HTMLInputElement,bindAudio:(el:unknown)=>audioElement.value=el as HTMLAudioElement}
}
