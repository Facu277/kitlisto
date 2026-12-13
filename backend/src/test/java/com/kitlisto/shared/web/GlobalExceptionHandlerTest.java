package com.kitlisto.shared.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.http.HttpMethod;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void dataAccessErrorsBecomeAGeneric500AndOnlyTheSqlStateAndClassAreLogged(CapturedOutput output) {
        SQLException sql = new SQLException("INSERT INTO product VALUES ('secreto-123') violates uk", "23505");
        DataIntegrityViolationException ex = new DataIntegrityViolationException("could not execute: secreto-123", sql);

        ResponseEntity<Object> response = handler.dataAccess(ex, new ServletWebRequest(new MockHttpServletRequest()));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        ProblemDetail problem = (ProblemDetail) response.getBody();
        assertThat(problem.getProperties()).containsEntry("code", "INTERNAL_ERROR");
        assertThat(problem.getDetail()).doesNotContain("secreto").doesNotContain("INSERT");
        assertThat(output.getAll()).contains("DataIntegrityViolationException").contains("SQLState=23505")
                .doesNotContain("secreto-123").doesNotContain("INSERT INTO");
    }

    @Test
    void noResourceFoundDoesNotEchoThePath() {
        NoResourceFoundException ex = new NoResourceFoundException(HttpMethod.GET, "/api/v1/ruta-reflejada-ZZZ", "ruta-reflejada-ZZZ");
        ResponseEntity<Object> response = handler.handleNoResourceFoundException(ex, new org.springframework.http.HttpHeaders(),
                org.springframework.http.HttpStatus.NOT_FOUND, new ServletWebRequest(new MockHttpServletRequest()));

        ProblemDetail problem = (ProblemDetail) response.getBody();
        assertThat(problem.getDetail()).doesNotContain("ZZZ");
        assertThat(String.valueOf(problem.getInstance())).doesNotContain("ZZZ");
        assertThat(problem.getProperties()).containsEntry("code", "NOT_FOUND");
    }
}
