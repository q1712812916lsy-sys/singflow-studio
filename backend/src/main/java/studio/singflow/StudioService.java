package studio.singflow;

import com.fasterxml.jackson.databind.*;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;
import java.util.*;
import static studio.singflow.Models.*;

@Service
public class StudioService {
    public static final String SKILL_VERSION="seedance-20/6.7.0 + singflow/0.2";
    private final RecordStore store;
    private final ObjectMapper mapper;
    private final SingingSkill skill;
    public StudioService(RecordStore store,ObjectMapper mapper,SingingSkill skill){this.store=store;this.mapper=mapper;this.skill=skill;}
    @PostConstruct
    void seed(){
        if(store.list("engines",Engine.class).isEmpty()){
            saveEngine(new Engine("local-render","本机媒体合成","LOCAL_RENDER","","",true,json("{}"),null));
            saveEngine(new Engine("comfyui","本地 ComfyUI","COMFYUI","http://127.0.0.1:8188","",false,json("{\"inputDirectory\":\"\",\"pollIntervalMs\":1500,\"timeoutSeconds\":1800}"),null));
            saveEngine(new Engine("http-api","通用模型 API","HTTP_API","","STUDIO_API_KEY",false,json("{\"uploadPath\":\"/assets\",\"uploadResultPointer\":\"/id\",\"submitPath\":\"/tasks\",\"statusPath\":\"/tasks/{id}\",\"taskIdPointer\":\"/id\",\"statusPointer\":\"/status\",\"outputPointer\":\"/output/url\",\"authHeader\":\"Authorization\",\"authPrefix\":\"Bearer \",\"pollIntervalMs\":2000,\"timeoutSeconds\":1800}"),null));
        }
        if(store.list("templates",WorkflowTemplate.class).isEmpty()){
            saveTemplate(new WorkflowTemplate("media-check","原曲合成 · 媒体验证","LOCAL_RENDER","将静态图片或原视频与歌曲选段合成 MP4，用于验证上传、时间轴与导出；不生成演唱口型。",1,true,true,false,false,"FINAL",json("{}"),json("{}"),null));
            saveTemplate(new WorkflowTemplate("comfy-template","ComfyUI · 自定义工作流","COMFYUI","粘贴已验证工作流的 API JSON，绑定素材与提示词后启用。",1,true,true,false,false,"VISUAL",json("{}"),json("{\"outputNodeIds\":[]}"),null));
            saveTemplate(new WorkflowTemplate("http-template","通用异步 API · 协议模板","HTTP_API","示例请求契约。需要按目标服务修改执行端路径、响应指针和请求体；能力开关须按实测填写。",1,true,true,false,false,"VISUAL",json("{\"prompt\":\"{{prompt}}\",\"duration\":\"{{duration}}\",\"aspectRatio\":\"{{aspectRatio}}\",\"song\":\"{{song}}\",\"video\":\"{{video}}\",\"performers\":\"{{performers}}\"}"),json("{}"),null));
        }
    }
    public Project createProject(String title){
        String now=RecordStore.now();
        Project p=new Project(RecordStore.id(),title==null||title.isBlank()?"未命名演唱项目":title,"PHOTO","SOLO",null,null,0,10,"9:16","natural","","",List.of(new Performer("A","演唱者 A","#8b7cf8",null,null,0,List.of(new Segment(0,10)))),null,null,false,now,now);
        store.put("projects",p.id(),p);return p;
    }
    public Project saveProject(String id,Project input){
        Project old=store.require("projects",id,Project.class);
        if(input.title()==null||input.title().isBlank()||input.title().length()>100)throw StudioException.bad("项目名应为 1–100 个字符");
        if(!Set.of("PHOTO","VIDEO").contains(input.mode()))throw StudioException.bad("创作模式无效");
        if(!Set.of("SOLO","CHORUS","TURNS","HARMONY").contains(input.singingMode()))throw StudioException.bad("演唱模式无效");
        if(!Set.of("9:16","16:9","1:1").contains(input.aspectRatio()))throw StudioException.bad("画面比例无效");
        if(!Double.isFinite(input.duration())||input.duration()<4||input.duration()>15)throw StudioException.bad("首版片段长度为 4–15 秒");
        if(!Double.isFinite(input.songStart())||input.songStart()<0)throw StudioException.bad("歌曲起点无效");
        if(input.performers()==null||input.performers().isEmpty()||input.performers().size()>8)throw StudioException.bad("请配置 1–8 位角色，实际可用人数由模板决定");
        var ids=new HashSet<String>();
        Asset sceneAsset=store.find("assets",input.visualAssetId(),Asset.class).orElse(null);
        for(String text:List.of(input.sceneDirection().start(),input.sceneDirection().change(),input.sceneDirection().end(),input.sceneDirection().camera(),input.sceneDirection().lighting()))limit(text,1500);
        for(Performer p:input.performers()){
            if(p.id()==null||!p.id().matches("[A-H]")||!ids.add(p.id()))throw StudioException.bad("角色标识必须唯一，使用 A–H");
            if(p.name()==null||p.name().isBlank()||p.name().length()>50)throw StudioException.bad("请填写角色名称（最多 50 字）");
            if(!Double.isFinite(p.vocalOffset())||p.vocalOffset()<0)throw StudioException.bad("人声轨起点不能小于 0");
            if(p.segments()==null||p.segments().size()>40)throw StudioException.bad("每人最多 40 个演唱区间");
            limit(p.expression(),800);limit(p.expressionChange(),800);limit(p.action(),800);
            if(p.sceneRegion()!=null){
                if(!input.mode().equals("PHOTO"))throw StudioException.bad("当前角色框选只用于照片，视频人物跟踪需专用工作流");
                ImageRegions.pixels(p.sceneRegion(),sceneAsset);
            }
            double last=-1;
            for(Segment s:p.segments().stream().sorted(Comparator.comparingDouble(Segment::start)).toList()){
                if(!Double.isFinite(s.start())||!Double.isFinite(s.end())||s.start()<0||s.end()<=s.start()||s.end()>input.duration()+0.001||s.start()<last)throw StudioException.bad(p.name()+" 的演唱区间越界或重叠");
                last=s.end();
            }
        }
        for(String assetId:projectAssetIds(input))store.require("assets",assetId,Asset.class);
        var p=new Project(id,input.title().trim(),input.mode(),input.singingMode(),blank(input.visualAssetId()),blank(input.songAssetId()),input.songStart(),input.duration(),input.aspectRatio(),input.style(),limit(input.description(),4000),limit(input.lyrics(),12000),input.performers(),blank(input.engineId()),blank(input.templateId()),input.rightsConfirmed(),old.createdAt(),RecordStore.now(),input.sceneDirection());
        store.put("projects",id,p);return p;
    }
    public Engine saveEngine(Engine e){
        if(e.name()==null||e.name().isBlank()||e.name().length()>100)throw StudioException.bad("请填写执行端名称");
        if(!Set.of("LOCAL_RENDER","COMFYUI","HTTP_API").contains(e.type()))throw StudioException.bad("执行端类型无效");
        if(e.apiKeyEnv()!=null&&!e.apiKeyEnv().isBlank()&&!e.apiKeyEnv().matches("[A-Z][A-Z0-9_]{0,100}"))throw StudioException.bad("密钥环境变量名应使用大写字母、数字和下划线");
        if(e.config()!=null&&!e.config().isObject())throw StudioException.bad("连接配置必须是 JSON 对象");
        if(e.baseUrl()!=null&&!e.baseUrl().isBlank())HttpTransport.validateBase(e.baseUrl());
        String id=e.id()==null||e.id().isBlank()?RecordStore.id():e.id();
        Engine result=new Engine(id,e.name().trim(),e.type(),e.baseUrl()==null?"":e.baseUrl().strip().replaceAll("/+$",""),e.apiKeyEnv()==null?"":e.apiKeyEnv(),e.enabled(),e.config()==null?json("{}"):e.config(),RecordStore.now());
        store.put("engines",id,result);return result;
    }
    public WorkflowTemplate saveTemplate(WorkflowTemplate t){
        if(t.name()==null||t.name().isBlank()||t.name().length()>100)throw StudioException.bad("请填写模板名称");
        if(!Set.of("LOCAL_RENDER","COMFYUI","HTTP_API").contains(t.engineType()))throw StudioException.bad("模板执行端类型无效");
        if(t.maxPerformers()<1||t.maxPerformers()>8)throw StudioException.bad("模板人数范围为 1–8");
        if(!Set.of("VISUAL","FINAL").contains(t.outputKind()))throw StudioException.bad("输出类型无效");
        if(t.body()==null||!t.body().isObject()||t.config()==null||!t.config().isObject())throw StudioException.bad("模板请求体和配置必须是 JSON 对象");
        String id=t.id()==null||t.id().isBlank()?RecordStore.id():t.id();
        WorkflowTemplate result=new WorkflowTemplate(id,t.name().trim(),t.engineType(),limit(t.description(),2000),t.maxPerformers(),t.supportsPhoto(),t.supportsVideo(),t.supportsIndependentVocals(),t.supportsSegments(),t.outputKind(),t.body(),t.config(),RecordStore.now(),t.supportsRegionBinding(),t.supportsSceneChanges(),t.supportsExpressionControl());
        store.put("templates",id,result);return result;
    }
    public Plan plan(String projectId){
        Project p=store.require("projects",projectId,Project.class);
        List<ValidationIssue> issues=new ArrayList<>();
        Asset song=store.find("assets",p.songAssetId(),Asset.class).orElse(null);
        if(song==null)error(issues,"SONG_MISSING","请上传歌曲或演唱音频");
        else if(!song.kind().equals("audio"))error(issues,"SONG_KIND","歌曲素材必须是音频");
        else if(p.songStart()+p.duration()>song.duration()+0.05)error(issues,"SONG_RANGE","歌曲选段超过实际时长，请调整起点或长度");
        Asset visual=store.find("assets",p.visualAssetId(),Asset.class).orElse(null);
        if(p.mode().equals("VIDEO")){
            if(visual==null||!visual.kind().equals("video"))error(issues,"VIDEO_MISSING","请上传原视频");
            else if(visual.duration()+0.05<p.duration())error(issues,"VIDEO_RANGE","原视频不足目标长度；当前版本使用原视频起点，不自动循环");
        }else if(visual!=null&&!visual.kind().equals("image"))error(issues,"IMAGE_KIND","照片模式的共同画面应为图片");
        else if(visual==null&&p.performers().stream().anyMatch(v->blank(v.imageAssetId())==null))error(issues,"IMAGE_MISSING","请上传共同画面，或为每位角色上传照片");
        for(Performer v:p.performers()){
            if(p.mode().equals("PHOTO")&&visual!=null&&visual.kind().equals("image")&&p.performers().size()>1&&v.sceneRegion()==null)error(issues,"REGION_REQUIRED","请在共同图片中标记 "+v.name()+" 的位置，避免人声绑错人物");
            if(v.sceneRegion()!=null){try{ImageRegions.pixels(v.sceneRegion(),visual);}catch(StudioException e){error(issues,"REGION_STALE",v.name()+"："+e.getMessage());}}
            if(v.imageAssetId()!=null&&!store.require("assets",v.imageAssetId(),Asset.class).kind().equals("image"))error(issues,"PORTRAIT_KIND",v.name()+" 的身份素材必须是图片");
            if(v.vocalAssetId()!=null&&!v.vocalAssetId().isBlank()){
                Asset a=store.require("assets",v.vocalAssetId(),Asset.class);
                if(!a.kind().equals("audio"))error(issues,"VOCAL_KIND",v.name()+" 的驱动轨必须是音频");
                else if(v.vocalOffset()+p.duration()>a.duration()+0.05)error(issues,"VOCAL_RANGE",v.name()+" 的独立人声不足所选窗口，请检查人声起点");
            }else if(p.singingMode().equals("HARMONY"))error(issues,"VOCAL_REQUIRED",v.name()+" 需要独立人声，混音不能自动等同于分声部");
        }
        if(p.performers().stream().allMatch(v->v.segments().isEmpty()))error(issues,"NO_SINGING","至少一位角色需要一个演唱区间");
        for(int i=0;i<p.performers().size();i++)for(int j=i+1;j<p.performers().size();j++){
            var a=p.performers().get(i);var b=p.performers().get(j);
            if(a.sceneRegion()!=null&&b.sceneRegion()!=null&&ImageRegions.overlap(a.sceneRegion(),b.sceneRegion())>.9)error(issues,"REGIONS_OVERLAP",a.name()+" 与 "+b.name()+" 的标记几乎相同，请分别框选不同人物");
        }
        Engine engine=store.find("engines",p.engineId(),Engine.class).orElse(null);
        WorkflowTemplate t=store.find("templates",p.templateId(),WorkflowTemplate.class).orElse(null);
        if(engine==null)error(issues,"ENGINE_MISSING","请选择执行端");
        else{
            if(!engine.enabled())error(issues,"ENGINE_DISABLED","执行端尚未启用，请在执行端管理中配置");
            if(!engine.type().equals("LOCAL_RENDER")&&engine.baseUrl().isBlank())error(issues,"ENGINE_URL","执行端缺少服务地址");
            if(!engine.apiKeyEnv().isBlank()&&System.getenv(engine.apiKeyEnv())==null)error(issues,"KEY_MISSING","服务端未配置密钥环境变量 "+engine.apiKeyEnv());
            if(engine.type().equals("COMFYUI")&&engine.config().path("inputDirectory").asText().isBlank())error(issues,"COMFY_DIRECTORY","请填写 ComfyUI 共享输入目录，视频和音频不会被假定支持图片上传接口");
        }
        if(t==null)error(issues,"TEMPLATE_MISSING","请选择工作流或 API 模板");
        else{
            if(engine!=null&&!engine.type().equals(t.engineType()))error(issues,"TYPE_MISMATCH","模板与执行端类型不一致");
            if(p.performers().size()>t.maxPerformers())error(issues,"PERFORMER_LIMIT","当前模板最多支持 "+t.maxPerformers()+" 位角色");
            if(p.mode().equals("PHOTO")&&!t.supportsPhoto()||p.mode().equals("VIDEO")&&!t.supportsVideo())error(issues,"MODE_UNSUPPORTED","当前模板不支持此创作模式");
            if(p.performers().stream().anyMatch(v->v.vocalAssetId()!=null&&!v.vocalAssetId().isBlank())&&!t.supportsIndependentVocals())error(issues,"VOCAL_UNSUPPORTED","当前模板未声明支持独立人声");
            boolean segmented=p.performers().stream().anyMatch(v->v.segments().size()!=1||v.segments().getFirst().start()>0.001||Math.abs(v.segments().getFirst().end()-p.duration())>0.001);
            if(segmented&&!t.supportsSegments())error(issues,"SEGMENTS_UNSUPPORTED","当前模板未声明支持角色开口区间");
            if(p.performers().stream().anyMatch(v->v.sceneRegion()!=null)&&!t.supportsRegionBinding())error(issues,"REGION_UNSUPPORTED","当前模板未声明支持合照角色定位，请配置人物区域绑定或选择兼容模板");
            if(p.sceneDirection().requested()&&!t.supportsSceneChanges())error(issues,"SCENE_UNSUPPORTED","当前模板未声明支持场景/镜头变化，纯口型处理不能执行这些画面指令");
            if(p.performers().stream().anyMatch(Performer::directed)&&!t.supportsExpressionControl())error(issues,"EXPRESSION_UNSUPPORTED","当前模板未声明支持表情与动作控制，请更换模板或清空相关描述");
            if(!p.description().isBlank()&&!t.supportsSceneChanges()&&!t.supportsExpressionControl())issues.add(new ValidationIssue("warning","PROMPT_LIMITED","当前模板未声明画面/表演指令能力，整体描述仅作备注。需要场景或表情变化时，请填写对应字段并选择兼容模板。"));
            if(t.engineType().equals("COMFYUI")&&t.body().isEmpty())error(issues,"GRAPH_MISSING","ComfyUI 模板尚未导入可执行的 API JSON");
            if(t.engineType().equals("LOCAL_RENDER"))issues.add(new ValidationIssue("warning","MEDIA_ONLY","本机媒体合成只验证画面、选段和原曲导出，不生成口型。"));
            if(t.outputKind().equals("FINAL")&&!t.engineType().equals("LOCAL_RENDER"))issues.add(new ValidationIssue("warning","FINAL_AUDIO","完整成片输出需人工检查原曲及口型；平台不会重复替换工作流已输出的声音。"));
        }
        if(!p.rightsConfirmed())error(issues,"RIGHTS_REQUIRED","请确认已获得本次素材的使用授权");
        if(p.sceneDirection().requested()||p.performers().stream().anyMatch(Performer::directed))issues.add(new ValidationIssue("info","DIRECTION_REVIEW","场景和表情变化交给执行端生成，实际遵循度需预览检查；口型时间仍按角色音轨单独驱动。"));
        if(p.performers().stream().anyMatch(v->v.vocalAssetId()==null||v.vocalAssetId().isBlank()))issues.add(new ValidationIssue("info","MIXED_DRIVE","未指定独立人声的角色使用歌曲选段驱动。本版本不自动分离主唱，建议上传清晰人声。"));
        var steps=new ArrayList<>(List.of("校验素材与角色时间轴","准备完整时轴的驱动音轨"));
        steps.add(engine==null?"等待执行端配置":engine.type().equals("LOCAL_RENDER")?"本机媒体合成（无口型生成）":engine.type().equals("COMFYUI")?"提交本地工作流并跟踪执行":"提交模型 API 并查询任务");
        steps.add(t!=null&&t.outputKind().equals("VISUAL")?"与原歌曲选段合成":"收集完整产物");steps.add("检查视频规格与时长");steps.add("预览、人工确认与导出");
        return new Plan(p,prompt(p),skill.version(),PlanFingerprint.of(mapper,p,engine,t,skill.version()),engine,t,issues,issues.stream().noneMatch(i->i.level().equals("error")),engine==null?"未配置":engine.name(),"ORIGINAL_MASTER",steps);
    }
    public String prompt(Project p){
        return skill.compile(p);
    }
    public Set<String> projectAssetIds(Project p){
        var ids=new LinkedHashSet<String>();
        if(blank(p.visualAssetId())!=null)ids.add(p.visualAssetId());if(blank(p.songAssetId())!=null)ids.add(p.songAssetId());
        if(p.performers()!=null)for(var v:p.performers()){if(blank(v.imageAssetId())!=null)ids.add(v.imageAssetId());if(blank(v.vocalAssetId())!=null)ids.add(v.vocalAssetId());}return ids;
    }
    private void error(List<ValidationIssue> list,String code,String text){list.add(new ValidationIssue("error",code,text));}
    public JsonNode json(String text){try{return mapper.readTree(text);}catch(Exception e){throw new IllegalArgumentException(e);}}
    public static String blank(String s){return s==null||s.isBlank()?null:s;}
    private String limit(String s,int max){if(s!=null&&s.length()>max)throw StudioException.bad("文本超过长度上限："+max);return s==null?"":s;}
}
