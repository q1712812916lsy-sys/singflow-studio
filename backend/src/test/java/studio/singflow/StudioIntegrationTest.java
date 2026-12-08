package studio.singflow;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static studio.singflow.Models.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class StudioIntegrationTest {
    static final Path TEST_DIR=Path.of("target","integration-"+UUID.randomUUID()).toAbsolutePath();
    static final Path IMAGE=TEST_DIR.resolve("portrait.png"),SONG=TEST_DIR.resolve("song.wav"),VIDEO=TEST_DIR.resolve("visual.mp4");
    @Autowired TestRestTemplate rest;
    @Autowired ObjectMapper mapper;
    @Autowired MediaService media;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",()->"jdbc:h2:mem:integration;DB_CLOSE_DELAY=-1");
        r.add("studio.data-dir",()->TEST_DIR.resolve("data").toString());
    }
    @BeforeAll static void fixtures() throws Exception{
        Files.createDirectories(TEST_DIR);
        ffmpeg("-f","lavfi","-i","color=c=0x514661:s=320x320","-frames:v","1",IMAGE.toString());
        ffmpeg("-f","lavfi","-i","aevalsrc=0.2*sin(2*PI*if(lt(t\\,2)\\,440\\,880)*t):s=24000:d=8","-c:a","pcm_s16le",SONG.toString());
        ffmpeg("-f","lavfi","-i","color=c=0x514661:s=320x320:r=25:d=4","-c:v","libx264","-pix_fmt","yuv420p",VIDEO.toString());
    }
    static void ffmpeg(String... args) throws Exception{
        var cmd=new ArrayList<>(List.of("ffmpeg","-hide_banner","-loglevel","error","-y"));cmd.addAll(List.of(args));
        Process p=new ProcessBuilder(cmd).redirectErrorStream(true).start();String output=new String(p.getInputStream().readAllBytes());
        assertThat(p.waitFor()).as(output).isEqualTo(0);
    }
    Asset upload(Path file){
        MultiValueMap<String,Object> form=new LinkedMultiValueMap<>();form.add("file",new FileSystemResource(file));
        var headers=new HttpHeaders();headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        var response=rest.postForEntity("/api/assets",new HttpEntity<>(form,headers),Asset.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);return response.getBody();
    }
    Project project(String engineId,String templateId,boolean multi){
        Asset image=upload(IMAGE),song=upload(SONG);
        Project empty=rest.postForObject("/api/projects",Map.of("title","集成测试"),Project.class);
        List<Performer> roles=multi?List.of(new Performer("A","A","#8b7cf8",null,null,0,List.of(new Segment(0,2)),new VisualRegion(image.id(),.1,.15,.3,.4),"","",""),new Performer("B","B","#df9c54",null,null,0,List.of(new Segment(2,4)),new VisualRegion(image.id(),.6,.15,.3,.4),"","","")):List.of(new Performer("A","A","#8b7cf8",image.id(),null,0,List.of(new Segment(0,4))));
        Project p=new Project(empty.id(),"集成测试","PHOTO",multi?"TURNS":"SOLO",image.id(),song.id(),2,4,"1:1","natural","测试描述","",roles,engineId,templateId,true,empty.createdAt(),empty.updatedAt());
        rest.put("/api/projects/"+p.id(),p);return rest.getForObject("/api/projects/"+p.id(),Project.class);
    }
    Job submit(Project p,String key){Plan plan=rest.getForObject("/api/projects/"+p.id()+"/plan",Plan.class);var r=rest.postForEntity("/api/jobs",new Submission(p.id(),key,plan.fingerprint()),Job.class);assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);return r.getBody();}
    Job waitFor(String id,String... states){AtomicReference<Job> result=new AtomicReference<>();await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).untilAsserted(()->{Job j=rest.getForObject("/api/jobs/"+id,Job.class);result.set(j);assertThat(j.status).as(j.message).isIn((Object[])states);});return result.get();}
    @Test void localMediaPipelinePreservesSelectedAudioAndIsIdempotent() throws Exception{
        Project p=project("local-render","media-check",false);
        Plan plan=rest.getForObject("/api/projects/"+p.id()+"/plan",Plan.class);assertThat(plan.executable()).isTrue();
        assertThat(plan.issues()).anyMatch(i->i.code().equals("MEDIA_ONLY"));
        String key=UUID.randomUUID().toString();Job first=submit(p,key),duplicate=submit(p,key);assertThat(duplicate.id).isEqualTo(first.id);
        Job done=waitFor(first.id,"COMPLETED");assertThat(done.message).contains("未生成演唱口型");
        var meta=media.probe(media.path(done.outputAssetId));assertThat(meta.path("format").path("duration").asDouble()).isCloseTo(4,within(.08));
        Path pcm=TEST_DIR.resolve("selected-audio.pcm");ffmpeg("-i",media.path(done.outputAssetId).toString(),"-map","0:a:0","-t","1","-ac","1","-ar","8000","-f","s16le",pcm.toString());
        ByteBuffer data=ByteBuffer.wrap(Files.readAllBytes(pcm)).order(ByteOrder.LITTLE_ENDIAN);int changes=0;short previous=0;while(data.remaining()>=2){short current=data.getShort();if(previous<0&&current>=0||previous>=0&&current<0)changes++;previous=current;}
        assertThat(changes/2.0).as("Selected audio starts after 2s, where the fixture changes from 440Hz to 880Hz").isBetween(850.0,910.0);
    }
    @Test void rejectsCapabilityMismatchBeforeCreatingAJob(){
        Project p=project("local-render","media-check",true);
        Plan plan=rest.getForObject("/api/projects/"+p.id()+"/plan",Plan.class);
        assertThat(plan.executable()).isFalse();assertThat(plan.issues()).anyMatch(i->i.code().equals("PERFORMER_LIMIT"));
        var response=rest.postForEntity("/api/jobs",new Submission(p.id(),UUID.randomUUID().toString(),plan.fingerprint()),JsonNode.class);assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
    @Test void genericHttpBindsTwoPeopleAndRecoversDownloadWithoutResubmission() throws Exception{
        AtomicInteger submits=new AtomicInteger();AtomicReference<JsonNode> request=new AtomicReference<>();AtomicBoolean failDownload=new AtomicBoolean(true);
        HttpServer remote=server(exchange->{
            switch(exchange.getRequestURI().getPath()){
                case "/assets"->{exchange.getRequestBody().readAllBytes();json(exchange,200,"{\"id\":\"file-"+UUID.randomUUID()+"\"}");}
                case "/tasks"->{submits.incrementAndGet();request.set(mapper.readTree(exchange.getRequestBody()));json(exchange,202,"{\"id\":\"job-remote\"}");}
                case "/tasks/job-remote"->json(exchange,200,"{\"status\":\"completed\",\"output\":{\"url\":\"/output\"}}");
                case "/output"->{if(failDownload.get())json(exchange,503,"{}");else video(exchange);}
                default->json(exchange,404,"{}");
            }
        });
        try{
            String engine="http-"+UUID.randomUUID(),template="template-"+UUID.randomUUID();configureHttp(engine,template,remote);
            Project p=project(engine,template,true);
            var directed=mapper.valueToTree(p);var direction=mapper.createObjectNode().put("start","录音棚").put("change","背景逐渐过渡到夜间舞台").put("end","夜间舞台").put("camera","缓慢推进").put("lighting","柔和面光");
            ((com.fasterxml.jackson.databind.node.ObjectNode)directed).set("sceneDirection",direction);
            ((com.fasterxml.jackson.databind.node.ObjectNode)directed.path("performers").get(0)).put("expression","轻微微笑").put("expressionChange","轮到演唱时神态投入").put("action","轻轻点头");
            rest.put("/api/projects/"+p.id(),directed);p=rest.getForObject("/api/projects/"+p.id(),Project.class);
            assertThat(p.sceneDirection().change()).isEqualTo("背景逐渐过渡到夜间舞台");
            Job job=submit(p,UUID.randomUUID().toString());Job failed=waitFor(job.id,"FAILED");assertThat(failed.remoteTaskId).isEqualTo("job-remote");
            assertThat(request.get().path("duration").asDouble()).isEqualTo(4);
            assertThat(request.get().path("performers").size()).isEqualTo(2);
            assertThat(request.get().path("performers").get(1).path("segments").get(0).path("start").asDouble()).isEqualTo(2);
            assertThat(request.get().path("performers").get(0).path("audio").asText()).startsWith("file-");
            assertThat(request.get().path("performers").get(0).path("image").asText()).isEqualTo(request.get().path("performers").get(0).path("crop").asText());
            assertThat(request.get().path("performers").get(0).path("regionPixels").path("x").asInt()).isEqualTo(32);
            assertThat(request.get().path("performers").get(1).path("faceCenter").path("x").asInt()).isEqualTo(240);
            assertThat(request.get().path("performers").get(0).path("expression").asText()).isEqualTo("轻微微笑");
            assertThat(request.get().path("scene").path("change").asText()).isEqualTo("背景逐渐过渡到夜间舞台");
            assertThat(request.get().path("prompt").asText()).contains("角色 A 起始表情：轻微微笑","场景变化：背景逐渐过渡到夜间舞台");
            var cropMeta=media.probe(media.runDir(job.id).resolve("portrait-A.png"));assertThat(cropMeta.path("streams").get(0).path("width").asInt()).isEqualTo(96);assertThat(cropMeta.path("streams").get(0).path("height").asInt()).isEqualTo(128);
            Path b=media.runDir(job.id).resolve("vocal-B.wav");byte[] samples=Files.readAllBytes(b);assertThat(samples.length).isGreaterThan(4*24000*2);
            Path bRaw=TEST_DIR.resolve("b-early.pcm");ffmpeg("-i",b.toString(),"-t","1","-f","s16le",bRaw.toString());
            assertThat(Files.readAllBytes(bRaw)).containsOnly((byte)0);
            failDownload.set(false);var resume=rest.postForEntity("/api/jobs/"+job.id+"/resume",Map.of(),Job.class);assertThat(resume.getStatusCode()).isEqualTo(HttpStatus.OK);
            Job ready=waitFor(job.id,"REVIEW");assertThat(ready.outputAssetId).isNotBlank();assertThat(submits.get()).isEqualTo(1);
        }finally{remote.stop(0);}
    }
    @Test void ambiguousSubmissionStopsAndRequiresReconciliation() throws Exception{
        AtomicInteger submits=new AtomicInteger();
        HttpServer remote=server(e->{if(e.getRequestURI().getPath().equals("/assets")){e.getRequestBody().readAllBytes();json(e,200,"{\"id\":\"file\"}");}else{submits.incrementAndGet();e.getRequestBody().readAllBytes();json(e,202,"{\"accepted\":true}");}});
        try{
            String engine="unknown-"+UUID.randomUUID(),template="unknown-template-"+UUID.randomUUID();configureHttp(engine,template,remote);
            Project p=project(engine,template,false);String key=UUID.randomUUID().toString();Job first=submit(p,key);Job stopped=waitFor(first.id,"NEEDS_ATTENTION");
            assertThat(stopped.submitted).isTrue();assertThat(stopped.remoteTaskId).isNull();assertThat(submit(p,key).id).isEqualTo(first.id);
            var resume=rest.postForEntity("/api/jobs/"+first.id+"/resume",Map.of(),JsonNode.class);assertThat(resume.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);assertThat(submits.get()).isEqualTo(1);
        }finally{remote.stop(0);}
    }
    @Test void pollingFailureDoesNotPretendAnAcceptedTaskWasNeverSubmitted() throws Exception{
        AtomicInteger submits=new AtomicInteger();
        HttpServer remote=server(e->{switch(e.getRequestURI().getPath()){
            case "/assets"->{e.getRequestBody().readAllBytes();json(e,200,"{\"id\":\"file\"}");}
            case "/tasks"->{submits.incrementAndGet();e.getRequestBody().readAllBytes();json(e,202,"{\"id\":\"accepted-task\"}");}
            default->json(e,404,"{}");
        }});
        try{
            String engine="query-failure-"+UUID.randomUUID(),template="query-template-"+UUID.randomUUID();configureHttp(engine,template,remote);
            Job failed=waitFor(submit(project(engine,template,false),UUID.randomUUID().toString()).id,"FAILED");
            assertThat(failed.submitted).isTrue();assertThat(failed.remoteTaskId).isEqualTo("accepted-task");assertThat(submits.get()).isEqualTo(1);
        }finally{remote.stop(0);}
    }
    @Test void comfyWorkflowUsesSharedAssetsAndHistoryVideoOutput() throws Exception{
        AtomicReference<JsonNode> submitted=new AtomicReference<>();
        HttpServer remote=server(e->{switch(e.getRequestURI().getPath()){
            case "/prompt"->{submitted.set(mapper.readTree(e.getRequestBody()));json(e,200,"{\"prompt_id\":\"comfy-task\"}");}
            case "/history/comfy-task"->json(e,200,"{\"comfy-task\":{\"status\":{\"completed\":true,\"status_str\":\"success\"},\"outputs\":{\"7\":{\"gifs\":[{\"filename\":\"result.mp4\",\"subfolder\":\"\",\"type\":\"output\"}]}}}}");
            case "/view"->video(e);default->json(e,404,"{}");
        }});
        try{
            Path shared=TEST_DIR.resolve("comfy-input");Files.createDirectories(shared);String eid="comfy-"+UUID.randomUUID(),tid="graph-"+UUID.randomUUID();
            var config=mapper.createObjectNode().put("inputDirectory",shared.toString()).put("pollIntervalMs",500);
            rest.postForObject("/api/engines",new Engine(eid,"测试 ComfyUI","COMFYUI",base(remote),"",true,config,null),Engine.class);
            JsonNode body=mapper.readTree("{\"1\":{\"class_type\":\"TestInput\",\"inputs\":{\"image\":\"{{image}}\",\"audio\":\"{{performers.A.audio}}\",\"duration\":\"{{duration}}\"}}}");
            rest.postForObject("/api/templates",new WorkflowTemplate(tid,"测试图","COMFYUI","",1,true,true,false,true,"VISUAL",body,mapper.readTree("{\"outputNodeIds\":[\"7\"]}"),null),WorkflowTemplate.class);
            Project p=project(eid,tid,false);Job ready=waitFor(submit(p,UUID.randomUUID().toString()).id,"REVIEW");
            String audio=submitted.get().path("prompt").path("1").path("inputs").path("audio").asText();
            assertThat(Files.isRegularFile(shared.resolve(audio))).isTrue();assertThat(audio).startsWith("singflow-");assertThat(ready.remoteTaskId).isEqualTo("comfy-task");
        }finally{remote.stop(0);}
    }
    @Test void sameKeyWithChangedPlanIsRejected(){
        Project p=project("local-render","media-check",false);String key=UUID.randomUUID().toString();Job first=submit(p,key);waitFor(first.id,"COMPLETED");
        var modified=mapper.valueToTree(p);((com.fasterxml.jackson.databind.node.ObjectNode)modified).put("title","更改后的方案");rest.put("/api/projects/"+p.id(),modified);
        var response=rest.postForEntity("/api/jobs",new Submission(p.id(),key,"old-plan"),JsonNode.class);assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }
    @Test void refusesAnUnconfirmedOrStalePlan(){
        Project p=project("local-render","media-check",false);
        var response=rest.postForEntity("/api/jobs",new Submission(p.id(),UUID.randomUUID().toString(),"stale-plan"),JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().path("message").asText()).contains("重新查看");
    }
    @Test void changingAnExecutionTemplateInvalidatesTheReviewedPlan(){
        String tid="review-template-"+UUID.randomUUID();
        WorkflowTemplate template=new WorkflowTemplate(tid,"待确认模板","LOCAL_RENDER","",1,true,true,false,false,"FINAL",mapper.createObjectNode(),mapper.createObjectNode(),null);
        rest.postForObject("/api/templates",template,WorkflowTemplate.class);
        Project p=project("local-render",tid,false);Plan plan=rest.getForObject("/api/projects/"+p.id()+"/plan",Plan.class);
        rest.postForObject("/api/templates",new WorkflowTemplate(tid,"修改后的模板","LOCAL_RENDER","",1,true,true,false,false,"FINAL",mapper.createObjectNode(),mapper.createObjectNode(),null),WorkflowTemplate.class);
        var response=rest.postForEntity("/api/jobs",new Submission(p.id(),UUID.randomUUID().toString(),plan.fingerprint()),JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }
    void configureHttp(String engine,String template,HttpServer remote) throws Exception{
        JsonNode config=mapper.readTree("{\"uploadPath\":\"/assets\",\"uploadResultPointer\":\"/id\",\"submitPath\":\"/tasks\",\"statusPath\":\"/tasks/{id}\",\"taskIdPointer\":\"/id\",\"statusPointer\":\"/status\",\"outputPointer\":\"/output/url\",\"pollIntervalMs\":500}");
        rest.postForObject("/api/engines",new Engine(engine,"测试 API","HTTP_API",base(remote),"",true,config,null),Engine.class);
        JsonNode body=mapper.readTree("{\"prompt\":\"{{prompt}}\",\"duration\":\"{{duration}}\",\"performers\":\"{{performers}}\",\"scene\":\"{{scene}}\"}");
        rest.postForObject("/api/templates",new WorkflowTemplate(template,"双人协议测试","HTTP_API","",2,true,true,true,true,"VISUAL",body,mapper.createObjectNode(),null,true,true,true),WorkflowTemplate.class);
    }
    @Test void sharedPhotoRequiresASeparateRegionForEachPerformer(){
        Project p=project("local-render","media-check",true);var input=mapper.valueToTree(p);
        ((com.fasterxml.jackson.databind.node.ObjectNode)input.path("performers").get(1)).putNull("sceneRegion");rest.put("/api/projects/"+p.id(),input);
        Plan plan=rest.getForObject("/api/projects/"+p.id()+"/plan",Plan.class);assertThat(plan.executable()).isFalse();assertThat(plan.issues()).anyMatch(i->i.code().equals("REGION_REQUIRED"));
    }
    @Test void replacingPhotoRejectsStaleRoleRegions(){
        Project p=project("local-render","media-check",true);Asset replacement=upload(IMAGE);var input=mapper.valueToTree(p);((com.fasterxml.jackson.databind.node.ObjectNode)input).put("visualAssetId",replacement.id());
        var response=rest.exchange("/api/projects/"+p.id(),HttpMethod.PUT,new HttpEntity<>(input),JsonNode.class);assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);assertThat(response.getBody().path("message").asText()).contains("替换图片后");
    }
    @Test void expressionAndSceneChangesAreNotSilentlySentToAMediaOnlyEngine(){
        Project p=project("local-render","media-check",false);var input=mapper.valueToTree(p);((com.fasterxml.jackson.databind.node.ObjectNode)input).set("sceneDirection",mapper.createObjectNode().put("change","从录音棚变为舞台"));((com.fasterxml.jackson.databind.node.ObjectNode)input.path("performers").get(0)).put("expression","微笑");rest.put("/api/projects/"+p.id(),input);
        Plan plan=rest.getForObject("/api/projects/"+p.id()+"/plan",Plan.class);assertThat(plan.executable()).isFalse();assertThat(plan.issues()).anyMatch(i->i.code().equals("SCENE_UNSUPPORTED")).anyMatch(i->i.code().equals("EXPRESSION_UNSUPPORTED"));
        var response=rest.postForEntity("/api/jobs",new Submission(p.id(),UUID.randomUUID().toString(),plan.fingerprint()),JsonNode.class);assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
    HttpServer server(HttpHandler handler) throws Exception{HttpServer s=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);s.createContext("/",handler);s.start();return s;}
    String base(HttpServer s){return "http://127.0.0.1:"+s.getAddress().getPort();}
    void json(HttpExchange e,int status,String body) throws IOException{e.getResponseHeaders().set("Content-Type","application/json");byte[] bytes=body.getBytes(java.nio.charset.StandardCharsets.UTF_8);e.sendResponseHeaders(status,bytes.length);try(var out=e.getResponseBody()){out.write(bytes);}}
    void video(HttpExchange e) throws IOException{byte[] bytes=Files.readAllBytes(VIDEO);e.getResponseHeaders().set("Content-Type","video/mp4");e.sendResponseHeaders(200,bytes.length);try(var out=e.getResponseBody()){out.write(bytes);}}
}
