<script setup lang="ts">
import {AudioLines,Clapperboard,FolderOpen,ListVideo,Plug,Workflow,Plus,ChevronRight,ChevronDown,Upload,Image,Video,Music2,Users,User,Play,Pause,Settings2,Check,CheckCheck,X,ArrowUpRight,ArrowLeft,ArrowRight,Trash2,MoreHorizontal,Download,RefreshCw,Info,AlertCircle,Clock,Monitor,Cloud,FileJson,Copy,Save,LoaderCircle,ShieldCheck,SlidersHorizontal,Link,Volume2,LayoutGrid,Search,Film,Headphones,ExternalLink,TriangleAlert,CheckCircle2,Square,Eye,Layers} from 'lucide-vue-next'
import type {Component} from 'vue'
defineProps<{name:string;size?:number}>()
const icons:Record<string,Component>={AudioLines,Clapperboard,FolderOpen,ListVideo,Plug,Workflow,Plus,ChevronRight,ChevronDown,Upload,Image,Video,Music2,Users,User,Play,Pause,Settings2,Check,CheckCheck,X,ArrowUpRight,ArrowLeft,ArrowRight,Trash2,MoreHorizontal,Download,RefreshCw,Info,AlertCircle,Clock,Monitor,Cloud,FileJson,Copy,Save,LoaderCircle,ShieldCheck,SlidersHorizontal,Link,Volume2,LayoutGrid,Search,Film,Headphones,ExternalLink,TriangleAlert,CheckCircle2,Square,Eye,Layers}
</script>
<template><component :is="icons[name]||icons.Info" :size="size||18" :stroke-width="1.7" aria-hidden="true" /></template>
