<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted} from 'vue'
import type {Asset,Performer,VisualRegion} from './types'
import {content} from './api'
import {containSize,boxFromPoints,moveBox,clamp} from './regionGeometry'
const props=defineProps<{asset:Asset;performers:Performer[];selectedRoleId:string;marking:boolean}>()
const emit=defineEmits<{select:[id:string];region:[id:string,region:VisualRegion];finish:[]}>()
const root=ref<HTMLElement|null>(null),frame=ref<HTMLElement|null>(null),bounds=ref({width:0,height:0}),draft=ref<{id:string;region:VisualRegion}|null>(null)
const size=computed(()=>containSize(bounds.value.width,bounds.value.height,props.asset.width,props.asset.height))
const boxes=computed(()=>props.performers.map(p=>({id:p.id,name:p.name,color:p.color,region:draft.value?.id===p.id?draft.value.region:p.sceneRegion})).filter(p=>p.region?.assetId===props.asset.id))
let observer:ResizeObserver|undefined,cleanup:(()=>void)|undefined
function point(e:PointerEvent){const r=frame.value!.getBoundingClientRect();return {x:clamp((e.clientX-r.left)/r.width),y:clamp((e.clientY-r.top)/r.height)}}
function begin(e:PointerEvent,id:string,mode:'draw'|'move'|'resize'){
  if(e.button!==0||!frame.value)return;e.preventDefault();e.stopPropagation();cleanup?.();emit('select',id)
  const p=props.performers.find(p=>p.id===id);if(!p)return
  const start=point(e),old=p.sceneRegion?{...p.sceneRegion}:null
  if(mode!=='draw'&&!old)return
  draft.value={id,region:mode==='draw'?{assetId:props.asset.id,...boxFromPoints(start,start)}:old!}
  const move=(event:PointerEvent)=>{
    const current=point(event)
    if(mode==='draw')draft.value={id,region:{assetId:props.asset.id,...boxFromPoints(start,current)}}
    else if(mode==='move')draft.value={id,region:{assetId:props.asset.id,...moveBox(old!,current.x-start.x,current.y-start.y)}}
    else draft.value={id,region:{...old!,width:clamp(current.x-old!.x,.01,1-old!.x),height:clamp(current.y-old!.y,.01,1-old!.y)}}
  }
  const end=()=>{const region=draft.value?.region;if(region&&region.width*size.value.width>=6&&region.height*size.value.height>=6)emit('region',id,region);draft.value=null;emit('finish');cleanup?.()}
  const cancel=()=>{draft.value=null;emit('finish');cleanup?.()}
  cleanup=()=>{window.removeEventListener('pointermove',move);window.removeEventListener('pointerup',end);window.removeEventListener('pointercancel',cancel);cleanup=undefined}
  window.addEventListener('pointermove',move);window.addEventListener('pointerup',end,{once:true});window.addEventListener('pointercancel',cancel,{once:true})
}
function draw(e:PointerEvent){if(props.marking)begin(e,props.selectedRoleId,'draw')}
function keyMove(e:KeyboardEvent,p:typeof boxes.value[number]){
  if(!p.region||!['ArrowUp','ArrowDown','ArrowLeft','ArrowRight'].includes(e.key))return;e.preventDefault();const step=e.shiftKey?.05:.01
  emit('region',p.id,{assetId:props.asset.id,...moveBox(p.region,e.key==='ArrowLeft'?-step:e.key==='ArrowRight'?step:0,e.key==='ArrowUp'?-step:e.key==='ArrowDown'?step:0)})
}
onMounted(()=>{observer=new ResizeObserver(entries=>{const r=entries[0]?.contentRect;if(r)bounds.value={width:r.width,height:r.height}});if(root.value)observer.observe(root.value)})
onUnmounted(()=>{observer?.disconnect();cleanup?.()})
</script>
<template>
  <div class="photo-marker" ref="root" id="photo-marker">
    <div class="photo-marker-frame" :class="{marking}" ref="frame" :style="{width:size.width+'px',height:size.height+'px'}" @pointerdown="draw">
      <img :src="content(asset.id)" alt="共同图片：可为其中的每个角色标记脸部" draggable="false"/>
      <div v-for="p in boxes" :key="p.id" class="person-box" :class="{selected:p.id===selectedRoleId,drawing:marking}" :style="{left:p.region!.x*100+'%',top:p.region!.y*100+'%',width:p.region!.width*100+'%',height:p.region!.height*100+'%','--person-color':p.color}" role="button" tabindex="0" :aria-label="`角色 ${p.id} 的图片标记`" @pointerdown="!marking&&begin($event,p.id,'move')" @keydown="keyMove($event,p)" @click.stop="!marking&&emit('select',p.id)">
        <span class="person-box-label">{{p.id}} · {{p.name}}</span><span v-if="p.id===selectedRoleId&&!marking" class="person-box-resize" @pointerdown.stop="begin($event,p.id,'resize')" title="拖动调整区域大小"></span>
      </div>
    </div>
    <div class="marking-guide" v-if="marking">在图片内拖动，框选角色 {{selectedRoleId}} 的脸部 <button @click="emit('finish')">取消</button></div>
  </div>
</template>
