package studio.singflow;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.MessageDigest;
import java.util.*;
import static studio.singflow.Models.*;

public final class PlanFingerprint {
    private PlanFingerprint(){}
    public static String of(ObjectMapper mapper,Project p,Engine engine,WorkflowTemplate template,String skillVersion){
        try{ObjectNode tree=mapper.valueToTree(p);tree.remove(List.of("createdAt","updatedAt"));ObjectNode envelope=mapper.createObjectNode();envelope.set("project",tree);envelope.set("engine",mapper.valueToTree(engine));envelope.set("template",mapper.valueToTree(template));envelope.put("skill",skillVersion);return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(envelope)));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
}
