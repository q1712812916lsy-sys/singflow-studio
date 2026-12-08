package studio.singflow;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static studio.singflow.Models.*;

class ImageRegionsTest {
    final Asset source=new Asset("group","group.png","image","image/png",100,0,1920,1080,"","group.png","");
    @Test void normalizedCoordinatesMapToOriginalImagePixels(){
        var pixels=ImageRegions.pixels(new VisualRegion("group",.1,.25,.25,.5),source);
        assertThat(pixels).isEqualTo(new ImageRegions.Pixels(192,270,480,540,1920,1080));
        assertThat(ImageRegions.center(pixels)).isEqualTo(new ImageRegions.Center(432,540));
    }
    @Test void rejectsInvalidOrStaleCoordinates(){
        assertThatThrownBy(()->ImageRegions.pixels(new VisualRegion("old",.1,.1,.2,.2),source)).hasMessageContaining("当前共同图片");
        assertThatThrownBy(()->ImageRegions.pixels(new VisualRegion("group",.9,.1,.3,.2),source)).hasMessageContaining("范围");
        assertThatThrownBy(()->ImageRegions.pixels(new VisualRegion("group",Double.NaN,.1,.3,.2),source)).hasMessageContaining("范围");
    }
    @Test void oldProjectJsonLoadsWithEmptyCreativeDirection() throws Exception{
        ObjectMapper mapper=new ObjectMapper();Project old=new Project("p","old","PHOTO","SOLO",null,null,0,4,"1:1","natural","","",List.of(new Performer("A","A","#fff",null,null,0,List.of(new Segment(0,4)))),null,null,false,"","");
        ObjectNode json=mapper.valueToTree(old);json.remove("sceneDirection");((ObjectNode)json.path("performers").get(0)).remove(List.of("sceneRegion","expression","expressionChange","action"));
        Project loaded=mapper.treeToValue(json,Project.class);assertThat(loaded.sceneDirection().requested()).isFalse();assertThat(loaded.performers().getFirst().expression()).isEmpty();assertThat(loaded.performers().getFirst().sceneRegion()).isNull();
    }
    @Test void explicitVideoSceneAndExpressionDirectionsOverrideDefaultPreservation() throws Exception{
        SingingSkill skill=new SingingSkill(new ObjectMapper());Performer a=new Performer("A","甲","#fff",null,null,0,List.of(new Segment(0,4)),null,"微笑","唱完放松","轻轻点头");
        Project p=new Project("p","scene","VIDEO","SOLO",null,null,0,4,"1:1","natural","保持服装","",List.of(a),null,null,false,"","",new SceneDirection("录音棚","逐渐过渡到舞台","舞台","缓慢推进","柔光"));
        String prompt=skill.compile(p);assertThat(prompt).contains("起始场景：录音棚","场景变化：逐渐过渡到舞台","角色 A 起始表情：微笑","角色 A 表情变化：唱完放松").doesNotContain("保留原视频人物身份、服装、身体动作、背景和镜头");
    }
}
