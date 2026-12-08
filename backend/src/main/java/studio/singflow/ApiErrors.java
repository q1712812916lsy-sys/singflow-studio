package studio.singflow;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import java.util.Map;

@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(StudioException.class) ResponseEntity<?> business(StudioException e){return ResponseEntity.status(e.status).body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(MaxUploadSizeExceededException.class) ResponseEntity<?> size(Exception e){return ResponseEntity.status(413).body(Map.of("message","上传文件过大，单文件上限 200 MB"));}
    @ExceptionHandler(HttpMessageNotReadableException.class) ResponseEntity<?> json(Exception e){return ResponseEntity.badRequest().body(Map.of("message","请求格式无效，请检查字段与 JSON 格式"));}
    @ExceptionHandler(Exception.class) ResponseEntity<?> unexpected(Exception e){org.slf4j.LoggerFactory.getLogger(ApiErrors.class).error("Unhandled application error",e);return ResponseEntity.status(500).body(Map.of("message","处理失败，请查看本机服务日志"));}
}
