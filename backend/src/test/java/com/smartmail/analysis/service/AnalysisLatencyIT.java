package com.smartmail.analysis.service;

import com.smartmail.analysis.entity.AiAnalysisTask;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"smartmail.ai.enabled=true","smartmail.ai.llm-enabled=false",
        "smartmail.auth.token-secret=isolated-synthetic-latency-test-only","smartmail.demo-seed.enabled=false",
        "smartmail.ai.plugin-token=latency-test-only","smartmail.native.base-url=http://127.0.0.1:1"})
@ActiveProfiles("sqlite")
@EnabledIfSystemProperty(named="latency.port", matches="[0-9]+")
class AnalysisLatencyIT {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) throws Exception {
        Path dir = Files.createTempDirectory("smail-latency");
        r.add("spring.datasource.url", () -> "jdbc:sqlite:" + dir.resolve("test.db").toString().replace('\\','/')
                + "?journal_mode=WAL&busy_timeout=5000&foreign_keys=on&synchronous=NORMAL");
        r.add("smartmail.storage.attachment-path", dir::toString);
        r.add("smartmail.ai.agent-base-url", () -> "http://127.0.0.1:" + System.getProperty("latency.port"));
    }

    @SpyBean AnalysisService analysis;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;

    @Test void measure() throws Exception {
        Map<Long,Long> started = new ConcurrentHashMap<>(), finished = new ConcurrentHashMap<>();
        doAnswer(call -> {
            AiAnalysisTask task = call.getArgument(0);
            long id = task.getMailId();
            started.putIfAbsent(id, System.nanoTime());
            call.callRealMethod();
            finished.put(id, System.nanoTime());
            return null;
        }).when(analysis).processOne(any());
        db.update("INSERT INTO sys_user(id,email,username,password_hash) VALUES(1,'u@example.test','Bench','hash')");
        db.update("INSERT INTO user_setting(user_id,ai_enabled) VALUES(1,1)");
        for (int i=1; i<=31; i++) {
            db.update("INSERT INTO mail_message(id,message_no,sender_id,sender_email,subject,content_text) VALUES(?,?,1,'u@example.test','Review','Please review the budget before Friday.')",i,"bench"+i);
            db.update("INSERT INTO mailbox_item(id,user_id,mail_id,folder,read_flag,star_flag,deleted_flag,priority) VALUES(?,1,?,'INBOX',0,0,0,'NORMAL')",i,i);
        }
        List<String> rows = new ArrayList<>();
        rows.add("burst,slot,mail_id,enqueue_ms,queue_ms,process_ms,read_ms,total_ms,mode");
        long[] before = new long[32], queued = new long[32];
        for (int round=0;round<=3;round++) {
            int lo = round==0 ? 1 : 2+(round-1)*10, hi=1+round*10;
            for(int i=lo;i<=hi;i++) {
                before[i]=System.nanoTime();
                analysis.createTask((long)i,(long)i,1L);
                queued[i]=System.nanoTime();
                Thread.sleep(3);
            }
            Set<Long> pending = new LinkedHashSet<>();
            for(long i=lo;i<=hi;i++) pending.add(i);
            while(!pending.isEmpty()) {
                Thread.sleep(2);
                assertTrue(System.nanoTime()-before[lo]<35_000_000_000L,"timeout: "+pending);
                for(var it=pending.iterator();it.hasNext();) {
                    long id=it.next();
                    if (!finished.containsKey(id)) continue;
                    int i=(int)id;
                    var task=db.queryForMap("SELECT status,retry_count,error_message FROM ai_analysis_task WHERE mail_id=?",id);
                    assertEquals("SUCCEEDED",task.get("status"),task.toString());
                    assertEquals(0,((Number)task.get("retry_count")).intValue());
                    String result=db.queryForObject("SELECT result_json FROM mail_ai_result WHERE mail_id=? AND user_id=1",String.class,id);
                    long end=System.nanoTime();
                    var value=json.readTree(result);
                    assertEquals("SUCCEEDED",value.path("status").asText());
                    assertEquals("Review",value.path("summary").path(0).asText(),result);
                    assertEquals("Please review the budget before Friday.",value.path("summary").path(1).asText());
                    String mode=value.path("modelInfo").path("mode").asText();
                    assertEquals("rules-fallback",mode,result);
                    long a=started.get(id), b=finished.get(id);
                    rows.add(String.format(Locale.ROOT,"%d,%d,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%s",round,i-lo+1,i,
                        (queued[i]-before[i])/1e6,(a-queued[i])/1e6,(b-a)/1e6,(end-b)/1e6,(end-before[i])/1e6,mode));
                    it.remove();
                }
            }
        }
        Files.write(Path.of("target","latency.csv"),rows);
    }
}
