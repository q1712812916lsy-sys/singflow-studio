package studio.singflow;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

public final class Models {
    private Models() {}
    public record Segment(double start, double end) {}
    public record VisualRegion(String assetId,double x,double y,double width,double height) {}
    public record SceneDirection(String start,String change,String end,String camera,String lighting) {
        public SceneDirection { start=text(start);change=text(change);end=text(end);camera=text(camera);lighting=text(lighting); }
        public boolean requested(){return !(start+change+end+camera+lighting).isBlank();}
    }
    public record Performer(String id, String name, String color, String imageAssetId,
                            String vocalAssetId, double vocalOffset, List<Segment> segments,
                            VisualRegion sceneRegion,String expression,String expressionChange,String action) {
        public Performer { expression=text(expression);expressionChange=text(expressionChange);action=text(action); }
        public Performer(String id,String name,String color,String imageAssetId,String vocalAssetId,double vocalOffset,List<Segment> segments){this(id,name,color,imageAssetId,vocalAssetId,vocalOffset,segments,null,"","","");}
        public boolean directed(){return !(expression+expressionChange+action).isBlank();}
    }
    public record Project(String id, String title, String mode, String singingMode,
                          String visualAssetId, String songAssetId, double songStart, double duration,
                          String aspectRatio, String style, String description, String lyrics,
                          List<Performer> performers, String engineId, String templateId,
                          boolean rightsConfirmed, String createdAt, String updatedAt,SceneDirection sceneDirection) {
        public Project { if(sceneDirection==null)sceneDirection=new SceneDirection("","","","",""); }
        public Project(String id,String title,String mode,String singingMode,String visualAssetId,String songAssetId,double songStart,double duration,String aspectRatio,String style,String description,String lyrics,List<Performer> performers,String engineId,String templateId,boolean rightsConfirmed,String createdAt,String updatedAt){this(id,title,mode,singingMode,visualAssetId,songAssetId,songStart,duration,aspectRatio,style,description,lyrics,performers,engineId,templateId,rightsConfirmed,createdAt,updatedAt,null);}
    }
    public record Asset(String id, String name, String kind, String mimeType, long size,
                        double duration, int width, int height, String sha256, String fileName, String createdAt) {}
    public record Engine(String id, String name, String type, String baseUrl,
                         String apiKeyEnv, boolean enabled, JsonNode config, String updatedAt) {}
    public record WorkflowTemplate(String id, String name, String engineType, String description,
                                   int maxPerformers, boolean supportsPhoto, boolean supportsVideo,
                                   boolean supportsIndependentVocals, boolean supportsSegments,
                                   String outputKind, JsonNode body, JsonNode config, String updatedAt,
                                   boolean supportsRegionBinding,boolean supportsSceneChanges,boolean supportsExpressionControl) {
        public WorkflowTemplate(String id,String name,String engineType,String description,int maxPerformers,boolean supportsPhoto,boolean supportsVideo,boolean supportsIndependentVocals,boolean supportsSegments,String outputKind,JsonNode body,JsonNode config,String updatedAt){this(id,name,engineType,description,maxPerformers,supportsPhoto,supportsVideo,supportsIndependentVocals,supportsSegments,outputKind,body,config,updatedAt,false,false,false);}
    }
    public record ValidationIssue(String level, String code, String message) {}
    public record Plan(Project project, String prompt, String skillVersion, String fingerprint,
                       Engine engineSnapshot, WorkflowTemplate templateSnapshot,
                       List<ValidationIssue> issues, boolean executable, String executionLabel,
                       String audioPolicy, List<String> steps) {}
    public record JobEvent(String at, String stage, String message) {}
    public static class Job {
        public String id;
        public String projectId;
        public String projectTitle;
        public String engineId;
        public String templateId;
        public String status;
        public String stage;
        public String message;
        public String prompt;
        public String remoteTaskId;
        public String outputAssetId;
        public String createdAt;
        public String updatedAt;
        public String idempotencyKey;
        public String requestHash;
        public boolean cancelRequested;
        public boolean submitted;
        public Project snapshot;
        public Engine engineSnapshot;
        public WorkflowTemplate templateSnapshot;
        public List<JobEvent> events = new ArrayList<>();
    }
    public record Submission(String projectId, String idempotencyKey, String planFingerprint) {}
    public record ConnectionResult(boolean connected, String message, JsonNode details) {}
    public record StudioInfo(String name, String version, String skillVersion, boolean ffmpegAvailable,
                             String storage, String deploymentMode) {}
    private static String text(String value){return value==null?"":value;}
}
