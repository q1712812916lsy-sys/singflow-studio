package studio.singflow;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import static studio.singflow.Models.*;

@Service
public class JobService {
    private final RecordStore store;
    private final StudioService studio;
    private final ConnectorService connectors;
    private final ObjectMapper mapper;
    private final ExecutorService workers;
    private final Set<String> running=ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<String,Semaphore> engineLocks=new ConcurrentHashMap<>();
    public JobService(RecordStore store,StudioService studio,ConnectorService connectors,ObjectMapper mapper,@Value("${studio.max-workers}") int count){
        this.store=store;this.studio=studio;this.connectors=connectors;this.mapper=mapper;
        this.workers=Executors.newFixedThreadPool(Math.max(1,Math.min(count,8)),Thread.ofPlatform().name("studio-job-",0).factory());
    }
    @PostConstruct void recover(){
        for(Job job:store.list("jobs",Job.class)){
            if(Set.of("QUEUED","PREPARING","SUBMITTING","EXECUTING","DOWNLOADING","COMPOSING","CHECKING","CANCEL_REQUESTED").contains(job.status)){
                if(job.remoteTaskId!=null){event(job,"NEEDS_ATTENTION","服务已重启，远程任务 ID 已保留，请恢复查询同一任务");}
                else if(job.submitted){event(job,"NEEDS_ATTENTION","服务已重启，提交结果不明确，请先绑定远程任务 ID 对账");}
                else{event(job,"QUEUED","服务已重启，等待恢复尚未提交的任务");schedule(job.id);}
            }
        }
    }
    @Transactional
    public synchronized Job submit(Submission input){
        if(input.idempotencyKey()==null||!input.idempotencyKey().matches("[A-Za-z0-9_-]{8,100}"))throw StudioException.bad("请提供 8–100 位幂等键");
        String key=input.projectId()+":"+input.idempotencyKey();
        Plan plan=studio.plan(input.projectId());Project project=plan.project();String hash=plan.fingerprint();
        Optional<String> existing=store.jobForKey(key);
        if(existing.isPresent()){
            Job old=store.require("jobs",existing.get(),Job.class);
            if(!Objects.equals(old.requestHash,hash))throw new StudioException(409,"相同幂等键对应的方案已改变，请刷新生成请求");return old;
        }
        if(input.planFingerprint()==null||!hash.equals(input.planFingerprint()))throw new StudioException(409,"方案已改变或尚未检查，请重新查看生成方案后提交");
        if(!plan.executable())throw StudioException.bad(plan.issues().stream().filter(i->i.level().equals("error")).map(ValidationIssue::message).collect(java.util.stream.Collectors.joining("；")));
        Job job=new Job();job.id=RecordStore.id();job.projectId=project.id();job.projectTitle=project.title();job.engineId=project.engineId();job.templateId=project.templateId();job.idempotencyKey=input.idempotencyKey();job.requestHash=hash;job.snapshot=project;
        job.engineSnapshot=plan.engineSnapshot();job.templateSnapshot=plan.templateSnapshot();job.prompt=plan.prompt();job.createdAt=RecordStore.now();event(job,"QUEUED","方案已冻结，任务进入队列");
        store.registerJobKey(key,job.id);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){schedule(job.id);}});
        return job;
    }
    public synchronized Job cancel(String id){
        Job job=store.require("jobs",id,Job.class);
        if(Set.of("COMPLETED","REVIEW","CANCELED","FAILED").contains(job.status))return job;
        job.cancelRequested=true;
        event(job,job.submitted?"CANCEL_REQUESTED":"CANCELED",job.submitted?"已请求取消发布；此适配器不保证中断远程生成，已发生费用可能保留":"尚未提交，任务已取消");return job;
    }
    public synchronized Job resume(String id,String remoteId){
        Job job=store.require("jobs",id,Job.class);
        if(running.contains(id))throw new StudioException(409,"任务仍在处理中");
        if(!Set.of("FAILED","NEEDS_ATTENTION").contains(job.status))throw StudioException.bad("当前任务无需恢复");
        if(remoteId!=null&&!remoteId.isBlank()){
            if(remoteId.length()>256||remoteId.contains("\n"))throw StudioException.bad("远程任务 ID 无效");job.remoteTaskId=remoteId.strip();
        }
        if(job.submitted&&(job.remoteTaskId==null||job.remoteTaskId.isBlank()))throw StudioException.bad("提交结果不明确，请先提供执行端已受理的任务 ID；不会自动重新生成");
        job.cancelRequested=false;event(job,"QUEUED",job.remoteTaskId==null?"恢复未提交的处理步骤":"恢复查询原任务，不重新提交生成");schedule(job.id);return job;
    }
    public synchronized Job approve(String id){
        Job job=store.require("jobs",id,Job.class);if(!"REVIEW".equals(job.status))throw StudioException.bad("该任务不在待检查状态");
        event(job,"COMPLETED","已人工确认口型、人物与原歌曲，作品完成");return job;
    }
    private void schedule(String id){if(running.add(id))workers.submit(()->execute(id));}
    private void execute(String id){
        Job job=store.require("jobs",id,Job.class);Semaphore engineLock=engineLocks.computeIfAbsent(job.engineId,k->new Semaphore(1));boolean acquired=false;
        try{
            engineLock.acquire();acquired=true;
            if(store.require("jobs",id,Job.class).cancelRequested)return;
            event(job,"PREPARING","开始准备已冻结方案");
            Asset asset=connectors.execute(job,new ConnectorService.Progress(){
                public void event(String stage,String message){JobService.this.event(job,stage,message);}
                public void beforeSubmit(){
                    synchronized(JobService.this){
                        if(store.require("jobs",id,Job.class).cancelRequested)throw StudioException.bad("任务在提交前已取消");
                        job.submitted=true;JobService.this.event(job,"SUBMITTING","正在提交，响应不明确时将停止并等待对账");
                    }
                }
                public void accepted(String remoteId){job.remoteTaskId=remoteId;JobService.this.event(job,"EXECUTING","执行端任务已登记");}
            });
            job.outputAssetId=asset.id();
            if(store.require("jobs",id,Job.class).cancelRequested)event(job,"CANCELED","执行端已结束，已取消发布；不代表未发生外部费用");
            else if(job.engineSnapshot.type().equals("LOCAL_RENDER"))event(job,"COMPLETED","媒体验证完成：已保留原曲；此作品未生成演唱口型");
            else event(job,"REVIEW","产物已归档，请人工检查口型、角色与原歌曲后确认完成");
        }catch(Exception e){
            boolean unknown=job.submitted&&(job.remoteTaskId==null||job.remoteTaskId.isBlank());
            if(unknown&&e instanceof HttpTransport.RemoteFailure r&&r.code>=400&&r.code<500){unknown=false;job.submitted=false;}
            if(store.require("jobs",id,Job.class).cancelRequested&&!job.submitted)event(job,"CANCELED","任务在提交前已取消");
            else event(job,unknown?"NEEDS_ATTENTION":"FAILED",(unknown?"提交结果不明确，请核对执行端任务后再恢复。":"")+safeMessage(e));
        }finally{if(acquired)engineLock.release();running.remove(id);}
    }
    private synchronized void event(Job job,String stage,String message){
        boolean requested=store.find("jobs",job.id,Job.class).map(j->j.cancelRequested).orElse(job.cancelRequested);job.cancelRequested=requested;
        job.status=stage;job.stage=stage;job.message=message;job.updatedAt=RecordStore.now();
        if(job.events.isEmpty()||!job.events.getLast().message().equals(message))job.events.add(new JobEvent(job.updatedAt,stage,message));
        if(job.events.size()>100)job.events.removeFirst();store.put("jobs",job.id,job);
    }
    private String safeMessage(Exception e){String m=e.getMessage();return m==null?"任务处理失败，请检查执行端和模板配置":m.substring(0,Math.min(700,m.length()));}
    @PreDestroy void stop(){workers.shutdownNow();}
}
