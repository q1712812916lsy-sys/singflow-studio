package studio.singflow;

import com.fasterxml.jackson.databind.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.util.stream.Collectors;
import static studio.singflow.Models.*;

@Component
public class SingingSkill {
    private final JsonNode policy;
    public SingingSkill(ObjectMapper mapper) throws IOException{
        try(var in=new ClassPathResource("skill/seedance-singing.json").getInputStream()){policy=mapper.readTree(in);}
    }
    public String version(){return policy.path("version").asText();}
    public String compile(Project p){
        String roles=p.performers().stream().map(v->v.id()+"（"+v.name()+"）").collect(Collectors.joining("、"));
        String assignments=p.performers().stream().map(v->v.id()+"开口区间："+(v.segments().isEmpty()?"无":v.segments().stream().map(s->MediaService.number(s.start())+"–"+MediaService.number(s.end())+"秒").collect(Collectors.joining("、")))).collect(Collectors.joining("；"));
        SceneDirection scene=p.sceneDirection();StringBuilder result=new StringBuilder("角色："+roles+"。");
        boolean directedScene=scene.requested();boolean directedAction=p.performers().stream().anyMatch(v->!v.action().isBlank());
        if(p.mode().equals("VIDEO")&&(directedScene||directedAction))result.append("以原视频中的人物身份与时间轴为依据，按下面明确指定的场景、镜头与角色表演执行变化，保持人物可辨识、嘴部清楚可见。");
        else if(p.mode().equals("PHOTO")&&directedAction)result.append("保持各角色身份、发型和服装稳定，嘴部清楚可见；表演动作以下面各角色明确给出的要求为准。");
        else result.append(policy.path(p.mode().equals("VIDEO")?"video":"photo").asText());
        if(!directedScene)result.append(policy.path(p.style().equals("stage")?"stage":"natural").asText());
        result.append(policy.path("waiting").asText()).append('\n').append(policy.path("referenceRule").asText());
        append(result,"起始场景",scene.start());append(result,"场景变化",scene.change());append(result,"结束场景",scene.end());append(result,"镜头要求",scene.camera());append(result,"光线要求",scene.lighting());
        for(Performer v:p.performers()){
            if(v.sceneRegion()!=null){VisualRegion r=v.sceneRegion();result.append("\n角色 ").append(v.id()).append(" 位于共同图片的标记区域，左上角归一化坐标（").append(MediaService.number(r.x())).append(',').append(MediaService.number(r.y())).append("），宽高（").append(MediaService.number(r.width())).append(',').append(MediaService.number(r.height())).append("）；按此区域绑定身份与人声，不将该角色的演唱转给其他人。");}
            append(result,"角色 "+v.id()+" 起始表情",v.expression());append(result,"角色 "+v.id()+" 表情变化",v.expressionChange());append(result,"角色 "+v.id()+" 表演动作",v.action());
        }
        result.append('\n').append(assignments).append('。').append(policy.path("timelineNote").asText());
        append(result,"整体补充要求",p.description());return result.toString();
    }
    private void append(StringBuilder builder,String label,String text){
        if(text==null||text.isBlank())return;
        String value=text.strip();builder.append('\n').append(label).append('：').append(value);
        if(!"。！？.!?；;".contains(value.substring(value.length()-1)))builder.append('。');
    }
}
