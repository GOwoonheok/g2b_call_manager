package kr.pps.industry;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.concurrent.Callable;

/** 자동 실행 한 번의 시작·끝·결과를 job_run 에 남긴다. 결과 문구가 "건너뜀:"으로 시작하면 SKIPPED. */
final class JobLog {
    private JobLog() { }

    static void run(JdbcTemplate jdbc, String job, Callable<String> body) {
        Long id = jdbc.queryForObject("insert into job_run(job) values (?) returning id", Long.class, job);
        String status = "OK", result;
        try {
            result = body.call();
            if (result != null && result.startsWith("건너뜀")) status = "SKIPPED";
        } catch (Exception e) {
            status = "FAILED"; result = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
        jdbc.update("update job_run set finished_at=now(), status=?, result=? where id=?", status, result == null ? null : (result.length() > 480 ? result.substring(0, 480) : result), id);
    }
}
