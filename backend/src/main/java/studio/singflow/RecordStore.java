package studio.singflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;

@Repository
public class RecordStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public RecordStore(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc; this.mapper = mapper;
        jdbc.execute("CREATE TABLE IF NOT EXISTS studio_records (bucket VARCHAR(40) NOT NULL, id VARCHAR(120) NOT NULL, payload TEXT NOT NULL, updated_at VARCHAR(40) NOT NULL, PRIMARY KEY(bucket,id))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS job_requests (request_key VARCHAR(180) PRIMARY KEY, job_id VARCHAR(120) NOT NULL)");
    }
    public <T> Optional<T> find(String bucket, String id, Class<T> type) {
        if (id == null || id.isBlank()) return Optional.empty();
        var rows = jdbc.queryForList("SELECT payload FROM studio_records WHERE bucket=? AND id=?", String.class, bucket, id);
        return rows.stream().findFirst().map(s -> read(s, type));
    }
    public <T> T require(String bucket, String id, Class<T> type) {
        return find(bucket,id,type).orElseThrow(() -> StudioException.missing("记录不存在："+bucket));
    }
    public <T> List<T> list(String bucket, Class<T> type) {
        return jdbc.queryForList("SELECT payload FROM studio_records WHERE bucket=? ORDER BY updated_at DESC",String.class,bucket).stream().map(s -> read(s,type)).toList();
    }
    @Transactional
    public synchronized void put(String bucket, String id, Object data) {
        try {
            String payload = mapper.writeValueAsString(data);
            int updated = jdbc.update("UPDATE studio_records SET payload=?,updated_at=? WHERE bucket=? AND id=?",payload,Instant.now().toString(),bucket,id);
            if (updated == 0) jdbc.update("INSERT INTO studio_records(bucket,id,payload,updated_at) VALUES (?,?,?,?)",bucket,id,payload,Instant.now().toString());
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }
    public void delete(String bucket, String id) { jdbc.update("DELETE FROM studio_records WHERE bucket=? AND id=?",bucket,id); }
    public Optional<String> jobForKey(String key) {
        return jdbc.queryForList("SELECT job_id FROM job_requests WHERE request_key=?",String.class,key).stream().findFirst();
    }
    public void registerJobKey(String key, String id) { jdbc.update("INSERT INTO job_requests(request_key,job_id) VALUES (?,?)",key,id); }
    private <T> T read(String value, Class<T> type) {
        try { return mapper.readValue(value,type); } catch (java.io.IOException e) { throw new IllegalStateException("保存的数据无法读取",e); }
    }
    public static String id() { return UUID.randomUUID().toString(); }
    public static String now() { return Instant.now().toString(); }
}
