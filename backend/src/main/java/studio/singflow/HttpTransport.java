package studio.singflow;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import static studio.singflow.Models.*;

@Component
public class HttpTransport {
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper mapper;
    public HttpTransport(ObjectMapper mapper){this.mapper=mapper;}
    public static URI validateBase(String url){
        try{URI u=URI.create(url);if(!Set.of("http","https").contains(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||u.getFragment()!=null)throw new IllegalArgumentException();return u;}
        catch(Exception e){throw StudioException.bad("请输入有效的 HTTP/HTTPS 服务地址，不要在地址中包含密钥");}
    }
    public URI endpoint(Engine e,String path){
        if(path==null||!path.startsWith("/")||path.startsWith("//")||path.contains("\\"))throw StudioException.bad("接口路径必须以 / 开头");
        URI base=validateBase(e.baseUrl());URI target=base.resolve(base.getPath().replaceAll("/+$","")+path);
        if(!Objects.equals(base.getHost(),target.getHost())||base.getPort()!=target.getPort())throw StudioException.bad("接口路径不能改变执行端地址");return target;
    }
    private HttpRequest.Builder request(Engine e,String path){
        var b=HttpRequest.newBuilder(endpoint(e,path)).timeout(Duration.ofSeconds(45));
        if(e.apiKeyEnv()!=null&&!e.apiKeyEnv().isBlank()){
            String secret=System.getenv(e.apiKeyEnv());if(secret==null||secret.isBlank())throw StudioException.bad("未配置服务端密钥："+e.apiKeyEnv());
            String header=e.config().path("authHeader").asText("Authorization"),prefix=e.config().path("authPrefix").asText("Bearer ");
            if(!header.matches("[A-Za-z][A-Za-z0-9-]{0,60}")||Set.of("host","content-length","connection").contains(header.toLowerCase()))throw StudioException.bad("鉴权请求头无效");
            b.header(header,prefix+secret);
        }
        return b;
    }
    public JsonNode get(Engine e,String path){return send(request(e,path).GET().build());}
    public JsonNode post(Engine e,String path,JsonNode body,String key){
        var b=request(e,path).header("Content-Type","application/json");
        String idem=e.config().path("idempotencyHeader").asText();if(!idem.isBlank())b.header(idem,key);
        return send(b.POST(HttpRequest.BodyPublishers.ofString(body.toString(),StandardCharsets.UTF_8)).build());
    }
    public JsonNode upload(Engine e,String path,Path file){
        String boundary="Singflow"+UUID.randomUUID().toString().replace("-","");
        String filename=file.getFileName().toString().replace("\"","");
        String field=e.config().path("uploadField").asText("file");
        if(!field.matches("[A-Za-z0-9_-]{1,50}"))throw StudioException.bad("上传字段名无效");
        byte[] header=("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+field+"\"; filename=\""+filename+"\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] tail=("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8);
        try{return send(request(e,path).header("Content-Type","multipart/form-data; boundary="+boundary).POST(HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofByteArray(header),HttpRequest.BodyPublishers.ofFile(file),HttpRequest.BodyPublishers.ofByteArray(tail))).build());}
        catch(FileNotFoundException ex){throw StudioException.bad("待上传素材不存在");}
    }
    private JsonNode send(HttpRequest request){
        try{
            var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
            try(var stream=response.body()){
                if(response.statusCode()<200||response.statusCode()>=300)throw new RemoteFailure(response.statusCode(),"执行端返回 HTTP "+response.statusCode()+"，请检查地址、权限和接口配置");
                byte[] body=stream.readNBytes(4*1024*1024+1);if(body.length>4*1024*1024)throw StudioException.bad("执行端响应超过 4 MB");
                return mapper.readTree(body);
            }
        }catch(RemoteFailure|StudioException e){throw e;}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("请求被中断",e);}
        catch(Exception e){throw new TransportFailure("无法确认执行端响应，请检查连接；提交阶段不会自动重复生成",e);}
    }
    public Path download(Engine engine,String url,Path target){
        URI uri=url.startsWith("/")?endpoint(engine,url):validateBase(url);
        try{
            var response=client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(120)).GET().build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var in=response.body()){
                if(response.statusCode()!=200)throw StudioException.bad("产物下载返回 HTTP "+response.statusCode()+"，可恢复查询同一任务");
                try(var out=Files.newOutputStream(target)){byte[] buf=new byte[65536];int n;long total=0;while((n=in.read(buf))!=-1){total+=n;if(total>250L*1024*1024)throw StudioException.bad("产物超过 250 MB 上限");out.write(buf,0,n);}}
            }
            return target;
        }catch(StudioException e){throw e;}catch(Exception e){throw StudioException.bad("产物下载失败，可恢复查询同一任务；不会重新提交生成");}
    }
    public static class TransportFailure extends RuntimeException{public TransportFailure(String message,Throwable cause){super(message,cause);}}
    public static class RemoteFailure extends RuntimeException{public final int code;public RemoteFailure(int code,String message){super(message);this.code=code;}}
}
