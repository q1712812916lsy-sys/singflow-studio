package studio.singflow;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Component;
import java.util.*;
import java.util.regex.*;

@Component
public class TemplateCompiler {
    private static final Pattern TOKEN=Pattern.compile("\\{\\{([A-Za-z0-9_.]+)}}");
    private final ObjectMapper mapper;
    public TemplateCompiler(ObjectMapper mapper){this.mapper=mapper;}
    public JsonNode compile(JsonNode node,Map<String,JsonNode> context){
        if(node.isObject()){
            ObjectNode out=mapper.createObjectNode();node.fields().forEachRemaining(e->out.set(e.getKey(),compile(e.getValue(),context)));return out;
        }
        if(node.isArray()){
            ArrayNode out=mapper.createArrayNode();node.forEach(n->out.add(compile(n,context)));return out;
        }
        if(!node.isTextual())return node.deepCopy();
        String value=node.asText();Matcher exact=TOKEN.matcher(value);
        if(exact.matches())return resolve(exact.group(1),context).deepCopy();
        Matcher m=TOKEN.matcher(value);StringBuilder out=new StringBuilder();
        while(m.find()){
            JsonNode v=resolve(m.group(1),context);
            if(v.isContainerNode())throw StudioException.bad("结构化变量必须独占一个字段："+m.group(1));
            m.appendReplacement(out,Matcher.quoteReplacement(v.isNull()?"":v.asText()));
        }
        m.appendTail(out);return TextNode.valueOf(out.toString());
    }
    private JsonNode resolve(String key,Map<String,JsonNode> values){
        if(!values.containsKey(key))throw StudioException.bad("模板包含未绑定变量："+key);return values.get(key);
    }
}
