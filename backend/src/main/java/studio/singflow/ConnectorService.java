package studio.singflow;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Service;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import static studio.singflow.Models.*;

@Service
public class ConnectorService {
    public interface Progress { void event(String stage,String message); void beforeSubmit(); void accepted(String id); }
    private final HttpTransport http;
    private final TemplateCompiler compiler;
    private final MediaService media;
    private final RecordStore store;
    private final ObjectMapper mapper;
    public ConnectorService(HttpTransport http,TemplateCompiler compiler,MediaService media,RecordStore store,ObjectMapper mapper){this.http=http;this.compiler=compiler;this.media=media;this.store=store;this.mapper=mapper;}
    public ConnectionResult test(Engine e){
        try{
            if(e.type().equals("LOCAL_RENDER"))return new ConnectionResult(media.available(),media.available()?"FFmpeg 已就绪，可执行媒体合成；此执行端不生成口型。":"FFmpeg 不可用，请配置 FFMPEG_PATH。",mapper.createObjectNode());
            String route=e.type().equals("COMFYUI")?"/system_stats":e.config().path("healthPath").asText();
            if(route.isBlank())return new ConnectionResult(false,"尚未配置 healthPath。请填写该服务的只读健康检查路径后测试；不会试提交生成。",mapper.createObjectNode());
            JsonNode data=http.get(e,route);
            ObjectNode details=mapper.createObjectNode();details.put("reachable",true);
            if(e.type().equals("COMFYUI"))details.set("devices",data.path("devices"));
            return new ConnectionResult(true,"执行端响应正常。模板能力仍需按实际工作流验证。",details);
        }catch(Exception ex){return new ConnectionResult(false,ex.getMessage(),mapper.createObjectNode());}
    }
    public Asset execute(Job job,Progress progress) throws Exception{
        Project p=job.snapshot;Engine engine=job.engineSnapshot;WorkflowTemplate t=job.templateSnapshot;
        Path dir=media.runDir(job.id);
        if(engine.type().equals("LOCAL_RENDER")){
            progress.event("COMPOSING","正在合成画面和原歌曲片段；此任务不生成口型");
            String visualId=p.visualAssetId()!=null?p.visualAssetId():p.performers().getFirst().imageAssetId();
            Asset a=store.require("assets",visualId,Asset.class);
            return media.compose(p,media.path(visualId),a.kind().equals("image"),job.id);
        }
        if(job.remoteTaskId==null||job.remoteTaskId.isBlank()){
            progress.event("PREPARING","准备素材和各角色完整时间轴的驱动音频");
            var files=prepareFiles(job,dir);
            Map<String,JsonNode> context=baseContext(job);
            if(engine.type().equals("COMFYUI")){
                Path input=Path.of(engine.config().path("inputDirectory").asText()).toAbsolutePath().normalize();
                if(!Files.isDirectory(input))throw StudioException.bad("ComfyUI 输入目录不存在，请检查共享目录配置");
                Path taskDir=input.resolve("singflow-"+job.id);Files.createDirectories(taskDir);
                for(var item:files.entrySet()){
                    Path output=taskDir.resolve(item.getValue().getFileName());Files.copy(item.getValue(),output,StandardCopyOption.REPLACE_EXISTING);
                    context.put(item.getKey(),TextNode.valueOf("singflow-"+job.id+"/"+output.getFileName()));
                }
            }else{
                String uploadPath=engine.config().path("uploadPath").asText();
                if(uploadPath.isBlank())throw StudioException.bad("通用 API 需要配置素材上传路径 uploadPath；请按目标接口适配");
                Map<Path,JsonNode> uploaded=new HashMap<>();
                for(var item:files.entrySet()){
                    if(uploaded.containsKey(item.getValue())){context.put(item.getKey(),uploaded.get(item.getValue()));continue;}
                    progress.event("UPLOADING","上传执行素材："+item.getKey());
                    JsonNode response=http.upload(engine,uploadPath,item.getValue());
                    JsonNode reference=pointer(response,engine.config().path("uploadResultPointer").asText("/id"));
                    if(reference.isMissingNode()||reference.isNull())throw StudioException.bad("素材上传结果缺少配置的引用字段");
                    context.put(item.getKey(),reference);
                    uploaded.put(item.getValue(),reference);
                }
            }
            context.putIfAbsent("video",NullNode.instance);context.putIfAbsent("image",NullNode.instance);
            ArrayNode people=mapper.createArrayNode();
            for(Performer performer:p.performers()){
                String prefix="performers."+performer.id()+".";
                context.putIfAbsent(prefix+"image",context.getOrDefault("image",NullNode.instance));
                context.put(prefix+"segments",mapper.valueToTree(performer.segments()));
                context.put(prefix+"region",mapper.valueToTree(performer.sceneRegion()));
                context.put(prefix+"expression",TextNode.valueOf(performer.expression()));context.put(prefix+"expressionChange",TextNode.valueOf(performer.expressionChange()));context.put(prefix+"action",TextNode.valueOf(performer.action()));
                if(performer.sceneRegion()!=null){
                    var region=ImageRegions.pixels(performer.sceneRegion(),store.require("assets",p.visualAssetId(),Asset.class));
                    context.put(prefix+"regionPixels",mapper.valueToTree(region));context.put(prefix+"faceCenter",mapper.valueToTree(ImageRegions.center(region)));
                }else{context.put(prefix+"regionPixels",NullNode.instance);context.put(prefix+"faceCenter",NullNode.instance);}
                context.putIfAbsent(prefix+"crop",NullNode.instance);
                ObjectNode person=mapper.createObjectNode();person.put("id",performer.id());person.put("name",performer.name());
                person.set("image",context.get(prefix+"image"));person.set("audio",context.get(prefix+"audio"));person.set("segments",context.get(prefix+"segments"));
                for(String field:List.of("region","regionPixels","faceCenter","crop","expression","expressionChange","action"))person.set(field,context.get(prefix+field));
                people.add(person);
            }
            context.put("performers",people);
            JsonNode body=compiler.compile(t.body(),context);
            if(engine.type().equals("COMFYUI")){ObjectNode wrapper=mapper.createObjectNode();wrapper.set("prompt",body);wrapper.put("client_id",job.id);body=wrapper;}
            progress.beforeSubmit();
            JsonNode response=http.post(engine,engine.type().equals("COMFYUI")?"/prompt":engine.config().path("submitPath").asText("/tasks"),body,job.id);
            String remoteId=pointer(response,engine.type().equals("COMFYUI")?"/prompt_id":engine.config().path("taskIdPointer").asText("/id")).asText();
            if(remoteId.isBlank()||remoteId.length()>256)throw new HttpTransport.TransportFailure("提交可能已受理，但响应中没有有效任务 ID；需要人工对账",null);
            progress.accepted(remoteId);
        }
        Path output=waitForOutput(job,dir,progress);
        progress.event("CHECKING","检查执行产物的实际视频时长和音轨");
        JsonNode meta=media.probe(output);double duration=meta.path("format").path("duration").asDouble();
        if(duration+0.08<p.duration())throw StudioException.bad("执行端视频短于目标窗口，不能静默拉伸歌曲，请调整模板后重做");
        if(t.outputKind().equals("VISUAL")){
            progress.event("COMPOSING","使用选中的原歌曲片段合成，保留音高和播放速度");
            return media.compose(p,output,false,job.id);
        }
        if(Math.abs(duration-p.duration())>0.1)throw StudioException.bad("完整成片时长与目标窗口不一致，请修正工作流，或使用 VISUAL 模式交由平台合成");
        boolean audio=false;for(JsonNode stream:meta.path("streams"))if(stream.path("codec_type").asText().equals("audio"))audio=true;
        if(!audio)throw StudioException.bad("模板声明输出完整成片，但结果缺少音轨，请改用 VISUAL 输出类型");
        return media.importVideo(output,p.title());
    }
    private LinkedHashMap<String,Path> prepareFiles(Job job,Path dir) throws Exception{
        Project p=job.snapshot;var files=new LinkedHashMap<String,Path>();
        files.put("song",media.masterWindow(p,dir.resolve("song.wav")));
        if(p.visualAssetId()!=null){
            Asset a=store.require("assets",p.visualAssetId(),Asset.class);
            if(a.kind().equals("video"))files.put("video",media.visualWindow(p,dir.resolve("visual.mp4")));
            else files.put("image",media.path(a.id()));
        }
        for(Performer v:p.performers()){
            String key="performers."+v.id()+".";
            if(v.sceneRegion()!=null){
                Path crop=media.cropPortrait(p.visualAssetId(),v.sceneRegion(),dir.resolve("portrait-"+v.id()+".png"));
                files.put(key+"crop",crop);if(v.imageAssetId()==null)files.put(key+"image",crop);
            }
            if(v.imageAssetId()!=null)files.put(key+"image",media.path(v.imageAssetId()));
            String vocal=v.vocalAssetId()!=null&&!v.vocalAssetId().isBlank()?v.vocalAssetId():p.songAssetId();
            double start=v.vocalAssetId()!=null&&!v.vocalAssetId().isBlank()?v.vocalOffset():p.songStart();
            files.put(key+"audio",media.audioWindow(vocal,start,p.duration(),dir.resolve("vocal-"+v.id()+".wav"),v.segments()));
        }
        return files;
    }
    private Map<String,JsonNode> baseContext(Job job){
        Map<String,JsonNode> context=new HashMap<>();Project p=job.snapshot;
        context.put("prompt",TextNode.valueOf(job.prompt));context.put("duration",DoubleNode.valueOf(p.duration()));context.put("aspectRatio",TextNode.valueOf(p.aspectRatio()));
        context.put("projectId",TextNode.valueOf(p.id()));context.put("jobId",TextNode.valueOf(job.id));context.put("mode",TextNode.valueOf(p.mode()));
        context.put("scene",mapper.valueToTree(p.sceneDirection()));
        context.put("scene.start",TextNode.valueOf(p.sceneDirection().start()));context.put("scene.change",TextNode.valueOf(p.sceneDirection().change()));context.put("scene.end",TextNode.valueOf(p.sceneDirection().end()));context.put("scene.camera",TextNode.valueOf(p.sceneDirection().camera()));context.put("scene.lighting",TextNode.valueOf(p.sceneDirection().lighting()));
        return context;
    }
    private Path waitForOutput(Job job,Path dir,Progress progress) throws Exception{
        Engine e=job.engineSnapshot;boolean comfy=e.type().equals("COMFYUI");
        long timeout=Math.max(10,Math.min(e.config().path("timeoutSeconds").asLong(1800),7200));
        long interval=Math.max(500,Math.min(e.config().path("pollIntervalMs").asLong(2000),10000));
        long end=System.nanoTime()+timeout*1_000_000_000L;
        progress.event("EXECUTING","执行端已受理，正在等待实际产物");
        while(System.nanoTime()<end){
            String task=URLEncoder.encode(job.remoteTaskId,StandardCharsets.UTF_8);
            JsonNode response=http.get(e,comfy?"/history/"+task:e.config().path("statusPath").asText("/tasks/{id}").replace("{id}",task));
            String outputUrl=null;
            if(comfy){
                JsonNode entry=response.path(job.remoteTaskId);
                if(entry.path("status").path("status_str").asText().equals("error"))throw StudioException.bad("ComfyUI 工作流执行失败，请查看工作流节点错误");
                JsonNode outputs=entry.path("outputs");
                Set<String> chosen=new HashSet<>();job.templateSnapshot.config().path("outputNodeIds").forEach(n->chosen.add(n.asText()));
                Iterator<Map.Entry<String,JsonNode>> it=outputs.fields();
                while(it.hasNext()&&outputUrl==null){var node=it.next();if(!chosen.isEmpty()&&!chosen.contains(node.getKey()))continue;
                    for(String field:List.of("videos","gifs","images"))for(JsonNode file:node.getValue().path(field)){
                        String name=file.path("filename").asText();if(!name.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|mov|webm)$"))continue;
                        String sub=file.path("subfolder").asText("");String type=file.path("type").asText("output");
                        outputUrl="/view?filename="+URLEncoder.encode(name,StandardCharsets.UTF_8)+"&subfolder="+URLEncoder.encode(sub,StandardCharsets.UTF_8)+"&type="+URLEncoder.encode(type,StandardCharsets.UTF_8);break;
                    }
                }
                if(!entry.isMissingNode()&&entry.path("status").path("completed").asBoolean(false)&&outputUrl==null)throw StudioException.bad("工作流已结束，但配置的输出节点中没有视频产物");
            }else{
                String state=pointer(response,e.config().path("statusPointer").asText("/status")).asText().toUpperCase(Locale.ROOT);
                if(state.isBlank())throw StudioException.bad("任务响应中缺少 statusPointer 指定的状态字段");
                Set<String> success=statuses(e,"successStatuses",Set.of("COMPLETED","SUCCEEDED","SUCCESS","DONE"));
                Set<String> failure=statuses(e,"failureStatuses",Set.of("FAILED","ERROR","CANCELED","CANCELLED"));
                if(failure.contains(state))throw StudioException.bad("执行端任务结束，状态："+state);
                if(success.contains(state)){
                    outputUrl=pointer(response,e.config().path("outputPointer").asText("/output/url")).asText();
                    if(outputUrl.isBlank())throw StudioException.bad("任务已完成，但 outputPointer 没有指向有效下载地址");
                }
            }
            if(outputUrl!=null){progress.event("DOWNLOADING","正在获取同一任务的执行产物");return http.download(e,outputUrl,dir.resolve("output.mp4"));}
            Thread.sleep(interval);
        }
        throw StudioException.bad("等待执行端超时，已保留任务 ID，可恢复查询；不会自动重复提交");
    }
    private Set<String> statuses(Engine e,String key,Set<String> defaults){JsonNode values=e.config().path(key);if(!values.isArray()||values.isEmpty())return defaults;Set<String> out=new HashSet<>();values.forEach(v->out.add(v.asText().toUpperCase(Locale.ROOT)));return out;}
    private JsonNode pointer(JsonNode node,String path){if(path==null||!path.startsWith("/"))throw StudioException.bad("响应指针必须采用 /id 这样的 JSON Pointer");return node.at(path);}
}
