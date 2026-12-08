package studio.singflow;

import com.fasterxml.jackson.databind.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static studio.singflow.Models.*;

@Service
public class MediaService {
    private final RecordStore store;
    private final ObjectMapper mapper;
    public final Path root;
    private final String ffmpeg;
    private final String ffprobe;
    private static final Set<String> EXTENSIONS = Set.of("jpg","jpeg","png","webp","mp3","wav","m4a","aac","flac","ogg","mp4","mov","webm");
    public MediaService(RecordStore store, ObjectMapper mapper, @Value("${studio.data-dir}") String root,
                        @Value("${studio.ffmpeg}") String ffmpeg, @Value("${studio.ffprobe}") String ffprobe) throws IOException {
        this.store=store; this.mapper=mapper; this.root=Path.of(root).toAbsolutePath().normalize();
        this.ffmpeg=ffmpeg; this.ffprobe=ffprobe;
        Files.createDirectories(this.root.resolve("assets")); Files.createDirectories(this.root.resolve("runs"));
    }
    public boolean available() {
        try { run(List.of(ffmpeg,"-version"),10); return true; } catch (Exception e) { return false; }
    }
    public Asset upload(MultipartFile file) throws IOException {
        if (file.isEmpty()) throw StudioException.bad("请选择非空素材");
        String name=Optional.ofNullable(file.getOriginalFilename()).orElse("upload");
        String ext=name.contains(".")?name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT):"";
        if (!EXTENSIONS.contains(ext)) throw StudioException.bad("不支持此格式，请上传图片、音频或视频");
        if (file.getSize()>200L*1024*1024) throw StudioException.bad("文件不能超过 200 MB");
        String id=RecordStore.id(); Path path=root.resolve("assets").resolve(id+"."+ext);
        try {
            file.transferTo(path);
            return register(id,name,path);
        } catch (Exception e) { Files.deleteIfExists(path); throw e; }
    }
    public Asset register(String id, String name, Path file) throws IOException {
        JsonNode meta=probe(file); JsonNode streams=meta.path("streams");
        String kind="audio", mime="audio/wav"; int width=0,height=0; boolean visual=false;
        for (JsonNode s:streams) {
            if (s.path("codec_type").asText().equals("video")) {
                width=s.path("width").asInt(); height=s.path("height").asInt(); visual=true;
                String format=meta.path("format").path("format_name").asText();
                kind=(format.contains("image")||format.contains("png")||format.contains("jpeg")||format.contains("webp"))?"image":"video";
            }
        }
        if (streams.isEmpty()) throw StudioException.bad("无法识别媒体内容，请检查文件是否损坏");
        String extension=file.toString().substring(file.toString().lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        mime=switch(extension){case "png"->"image/png";case "jpg","jpeg"->"image/jpeg";case "webp"->"image/webp";case "mp3"->"audio/mpeg";case "m4a"->"audio/mp4";case "mp4"->"video/mp4";case "mov"->"video/quicktime";case "webm"->"video/webm";case "wav"->"audio/wav";case "ogg"->"audio/ogg";case "flac"->"audio/flac";default->visual?"video/mp4":"audio/aac";};
        if (mime.startsWith("image/")) kind="image";
        double duration=meta.path("format").path("duration").asDouble(0);
        if (kind.equals("image")) duration=0;
        Asset asset=new Asset(id,name,kind,mime,Files.size(file),duration,width,height,hash(file),file.getFileName().toString(),RecordStore.now());
        store.put("assets",id,asset); return asset;
    }
    public Path path(String id) {
        Asset a=store.require("assets",id,Asset.class);
        Path file=root.resolve("assets").resolve(a.fileName()).normalize();
        if (!file.startsWith(root.resolve("assets"))) throw StudioException.bad("素材路径无效");
        if (!Files.isRegularFile(file)) throw StudioException.missing("素材文件已不存在");
        return file;
    }
    public Path runDir(String jobId) throws IOException { Path p=root.resolve("runs").resolve(jobId); Files.createDirectories(p); return p; }
    public JsonNode probe(Path file) {
        try { return mapper.readTree(run(List.of(ffprobe,"-v","error","-show_format","-show_streams","-of","json",file.toString()),25)); }
        catch (StudioException e) { throw e; } catch(Exception e) { throw StudioException.bad("媒体检查失败，请确认 FFprobe 可用且文件完整"); }
    }
    public Path audioWindow(String assetId,double start,double duration,Path output,List<Segment> active) {
        var cmd=new ArrayList<>(List.of(ffmpeg,"-hide_banner","-loglevel","error","-y","-ss",number(start),"-i",path(assetId).toString(),"-t",number(duration),"-vn","-ac","1","-ar","24000"));
        String filter="apad,atrim=duration="+number(duration);
        if (active!=null) {
            if (active.isEmpty()) filter+=",volume=0";
            else {
                String expression=active.stream().map(s->"between(t,"+number(s.start())+","+number(s.end())+")").collect(java.util.stream.Collectors.joining("+"));
                filter+=",volume='if("+expression+",1,0)':eval=frame";
            }
        }
        cmd.addAll(List.of("-af",filter,"-c:a","pcm_s16le",output.toString())); run(cmd,90); return output;
    }
    public Path masterWindow(Project p,Path output){
        run(List.of(ffmpeg,"-hide_banner","-loglevel","error","-y","-ss",number(p.songStart()),"-i",path(p.songAssetId()).toString(),"-t",number(p.duration()),"-vn","-ac","2","-ar","48000","-c:a","pcm_s16le",output.toString()),90);
        return output;
    }
    public Path cropPortrait(String imageId,VisualRegion region,Path output){
        Asset source=store.require("assets",imageId,Asset.class);var box=ImageRegions.pixels(region,source);
        run(List.of(ffmpeg,"-hide_banner","-loglevel","error","-y","-i",path(imageId).toString(),"-vf","format=rgb24,crop="+box.width()+":"+box.height()+":"+box.x()+":"+box.y(),"-frames:v","1",output.toString()),30);
        return output;
    }
    public Path visualWindow(Project p,Path output) {
        if (p.visualAssetId()==null || p.visualAssetId().isBlank()) throw StudioException.bad("缺少共同画面素材");
        var args=new ArrayList<>(List.of(ffmpeg,"-hide_banner","-loglevel","error","-y","-i",path(p.visualAssetId()).toString(),"-t",number(p.duration()),"-an","-c:v","libx264","-pix_fmt","yuv420p","-preset","fast",output.toString()));
        run(args,120); return output;
    }
    public Asset compose(Project p,Path visual,boolean image,String jobId) throws IOException {
        String id=RecordStore.id(); Path output=root.resolve("assets").resolve(id+".mp4");
        int w=p.aspectRatio().equals("9:16")?720:p.aspectRatio().equals("1:1")?720:1280;
        int h=p.aspectRatio().equals("16:9")?720:p.aspectRatio().equals("1:1")?720:1280;
        var cmd=new ArrayList<>(List.of(ffmpeg,"-hide_banner","-loglevel","error","-y"));
        if(image) cmd.addAll(List.of("-loop","1"));
        cmd.addAll(List.of("-i",visual.toString(),"-ss",number(p.songStart()),"-i",path(p.songAssetId()).toString(),"-map","0:v:0","-map","1:a:0","-t",number(p.duration()),"-vf","scale="+w+":"+h+":force_original_aspect_ratio=decrease,pad="+w+":"+h+":(ow-iw)/2:(oh-ih)/2:color=black,setsar=1,fps=25","-c:v","libx264","-preset","fast","-crf","20","-pix_fmt","yuv420p","-c:a","aac","-b:a","192k","-movflags","+faststart",output.toString()));
        try { run(cmd,240); return register(id,p.title()+".mp4",output); }
        catch(Exception e) { Files.deleteIfExists(output); throw e; }
    }
    public Asset importVideo(Path source,String title) throws IOException {
        String id=RecordStore.id(); Path target=root.resolve("assets").resolve(id+".mp4");
        try { run(List.of(ffmpeg,"-hide_banner","-loglevel","error","-y","-i",source.toString(),"-map","0:v:0","-map","0:a?","-c:v","libx264","-preset","fast","-crf","20","-pix_fmt","yuv420p","-c:a","aac","-movflags","+faststart",target.toString()),240);Asset a=register(id,title+".mp4",target); if(!a.kind().equals("video"))throw StudioException.bad("工作流输出必须是视频"); return a; }
        catch(Exception e){ Files.deleteIfExists(target); throw e; }
    }
    public String run(List<String> command,int seconds) {
        try {
            Path log=Files.createTempFile(root.resolve("runs"),"process-",".log");
            try {
                Process process=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
                if(!process.waitFor(seconds,TimeUnit.SECONDS)){process.destroyForcibly();throw StudioException.bad("媒体处理超时，请缩短片段后重试");}
                String text=Files.readString(log);
                if(process.exitValue()!=0)throw StudioException.bad("媒体处理失败："+text.substring(Math.max(0,text.length()-450)).replace(root.toString(),"[data]"));
                return text;
            } finally { Files.deleteIfExists(log); }
        } catch(IOException e){throw StudioException.bad("媒体工具不可用，请检查 FFmpeg / FFprobe 路径");}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("处理被中断",e);}
    }
    public static String number(double v){return String.format(Locale.ROOT,"%.4f",v);}
    public static String hash(Path file) throws IOException {
        try(var input=Files.newInputStream(file)){var digest=MessageDigest.getInstance("SHA-256");byte[] buffer=new byte[65536];int n;while((n=input.read(buffer))!=-1)digest.update(buffer,0,n);return HexFormat.of().formatHex(digest.digest());}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
