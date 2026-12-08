export async function api<T>(path:string,method='GET',body?:unknown):Promise<T>{
  let response:Response
  try {response=await fetch('/api'+path,{method,headers:body===undefined?{}:{'Content-Type':'application/json'},body:body===undefined?undefined:JSON.stringify(body)})}
  catch {throw new Error('无法连接本机服务，请确认 Java 后端已启动。')}
  const data=await response.json().catch(()=>({message:'服务响应格式无效'}))
  if(!response.ok)throw new Error(data.message||`请求失败 (${response.status})`)
  return data as T
}
export function upload(file:File,onProgress:(progress:number)=>void):Promise<import('./types').Asset>{
  return new Promise((resolve,reject)=>{
    const xhr=new XMLHttpRequest();xhr.open('POST','/api/assets');xhr.responseType='json'
    xhr.upload.onprogress=e=>{if(e.lengthComputable)onProgress(Math.round(e.loaded/e.total*100))}
    xhr.onload=()=>xhr.status>=200&&xhr.status<300?resolve(xhr.response):reject(new Error(xhr.response?.message||'上传失败'))
    xhr.onerror=()=>reject(new Error('上传连接中断，请重试'))
    const data=new FormData();data.append('file',file);xhr.send(data)
  })
}
export const content=(id:string|null|undefined,download=false)=>id?`/api/assets/${encodeURIComponent(id)}/content${download?'?download=true':''}`:''
export const clock=(seconds:number)=>`${Math.floor(Math.max(0,seconds)/60).toString().padStart(2,'0')}:${Math.floor(Math.max(0,seconds)%60).toString().padStart(2,'0')}`
export const size=(bytes:number)=>bytes>1024*1024?`${(bytes/1024/1024).toFixed(1)} MB`:`${Math.ceil(bytes/1024)} KB`
export const statusLabels:Record<string,string>={QUEUED:'排队中',PREPARING:'准备素材',UPLOADING:'上传素材',SUBMITTING:'提交中',EXECUTING:'执行中',DOWNLOADING:'收集产物',COMPOSING:'合成中',CHECKING:'检查产物',REVIEW:'待人工检查',COMPLETED:'已完成',CANCELED:'已取消',CANCEL_REQUESTED:'等待取消',FAILED:'执行失败',NEEDS_ATTENTION:'需要对账'}
export const isActive=(job:import('./types').Job)=>!['COMPLETED','REVIEW','CANCELED','FAILED','NEEDS_ATTENTION'].includes(job.status)
