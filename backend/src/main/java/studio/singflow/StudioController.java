package studio.singflow;

import org.springframework.core.io.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static studio.singflow.Models.*;

@RestController
@RequestMapping("/api")
public class StudioController {
    private final RecordStore store;private final StudioService studio;private final MediaService media;private final ConnectorService connectors;private final JobService jobs;
    public StudioController(RecordStore store,StudioService studio,MediaService media,ConnectorService connectors,JobService jobs){this.store=store;this.studio=studio;this.media=media;this.connectors=connectors;this.jobs=jobs;}
    @GetMapping("/info") public StudioInfo info(){return new StudioInfo("声幕 Singflow","0.2.0",StudioService.SKILL_VERSION,media.available(),"本地文件 + JDBC","本机单用户工作台");}
    @GetMapping("/projects") public List<Project> projects(){return store.list("projects",Project.class);}
    @PostMapping("/projects") public Project create(@RequestBody(required=false) Map<String,String> body){return studio.createProject(body==null?null:body.get("title"));}
    @GetMapping("/projects/{id}") public Project project(@PathVariable String id){return store.require("projects",id,Project.class);}
    @PutMapping("/projects/{id}") public Project save(@PathVariable String id,@RequestBody Project p){return studio.saveProject(id,p);}
    @DeleteMapping("/projects/{id}") public Map<String,Boolean> delete(@PathVariable String id){
        boolean active=store.list("jobs",Job.class).stream().anyMatch(j->id.equals(j.projectId)&&!Set.of("COMPLETED","REVIEW","CANCELED","FAILED","NEEDS_ATTENTION").contains(j.status));
        if(active)throw new StudioException(409,"项目有未结束任务，请先取消或等待完成");store.delete("projects",id);return Map.of("deleted",true);
    }
    @GetMapping("/projects/{id}/plan") public Plan plan(@PathVariable String id){return studio.plan(id);}
    @GetMapping("/assets") public List<Asset> assets(){return store.list("assets",Asset.class);}
    @PostMapping("/assets") public Asset upload(@RequestParam("file") MultipartFile file) throws IOException{return media.upload(file);}
    @GetMapping("/assets/{id}/content") public ResponseEntity<Resource> content(@PathVariable String id,@RequestParam(defaultValue="false") boolean download){
        Asset a=store.require("assets",id,Asset.class);var builder=ResponseEntity.ok().contentType(MediaType.parseMediaType(a.mimeType())).header("X-Content-Type-Options","nosniff").cacheControl(CacheControl.noCache());
        if(download)builder.header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(a.name(),StandardCharsets.UTF_8).build().toString());
        return builder.body(new FileSystemResource(media.path(id)));
    }
    @GetMapping("/engines") public List<Engine> engines(){return store.list("engines",Engine.class);}
    @PostMapping("/engines") public Engine engine(@RequestBody Engine e){return studio.saveEngine(e);}
    @PostMapping("/engines/{id}/test") public ConnectionResult test(@PathVariable String id){return connectors.test(store.require("engines",id,Engine.class));}
    @GetMapping("/templates") public List<WorkflowTemplate> templates(){return store.list("templates",WorkflowTemplate.class);}
    @PostMapping("/templates") public WorkflowTemplate template(@RequestBody WorkflowTemplate t){return studio.saveTemplate(t);}
    @GetMapping("/jobs") public List<Job> jobs(){return store.list("jobs",Job.class);}
    @GetMapping("/jobs/{id}") public Job job(@PathVariable String id){return store.require("jobs",id,Job.class);}
    @PostMapping("/jobs") public Job submit(@RequestBody Submission input){return jobs.submit(input);}
    @PostMapping("/jobs/{id}/cancel") public Job cancel(@PathVariable String id){return jobs.cancel(id);}
    @PostMapping("/jobs/{id}/resume") public Job resume(@PathVariable String id,@RequestBody(required=false) Map<String,String> body){return jobs.resume(id,body==null?null:body.get("remoteTaskId"));}
    @PostMapping("/jobs/{id}/approve") public Job approve(@PathVariable String id){return jobs.approve(id);}
}
