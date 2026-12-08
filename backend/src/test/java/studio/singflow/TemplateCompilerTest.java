package studio.singflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class TemplateCompilerTest {
    final ObjectMapper mapper=new ObjectMapper();
    final TemplateCompiler compiler=new TemplateCompiler(mapper);
    @Test void preservesStructuredTypesAndEscapesUserText() throws Exception{
        var body=mapper.readTree("{\"duration\":\"{{duration}}\",\"people\":\"{{performers}}\",\"text\":\"Prompt: {{prompt}}\"}");
        var actual=compiler.compile(body,Map.of("duration",mapper.valueToTree(4.5),"performers",mapper.readTree("[{\"id\":\"A\"}]"),"prompt",mapper.valueToTree("一句含\"引号\"、$ 和 \\ 的描述")));
        assertThat(actual.path("duration").isNumber()).isTrue();
        assertThat(actual.path("people").isArray()).isTrue();
        assertThat(mapper.readTree(actual.toString()).path("text").asText()).isEqualTo("Prompt: 一句含\"引号\"、$ 和 \\ 的描述");
    }
    @Test void rejectsUnboundAssetsInsteadOfSendingPlaceholder() throws Exception{
        var body=mapper.readTree("{\"image\":\"{{performers.B.image}}\"}");
        assertThatThrownBy(()->compiler.compile(body,Map.of())).isInstanceOf(StudioException.class).hasMessageContaining("未绑定变量");
    }
    @Test void doesNotSilentlyStringifyStructuredParameters() throws Exception{
        var body=mapper.readTree("{\"text\":\"People: {{performers}}\"}");
        assertThatThrownBy(()->compiler.compile(body,Map.of("performers",mapper.readTree("[]")))).hasMessageContaining("独占一个字段");
    }
}
