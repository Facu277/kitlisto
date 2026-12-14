package com.kitlisto.shared.web;

import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.InvalidRequestException;
import com.kitlisto.shared.ProblemResponses;
import com.kitlisto.shared.RequestIds;
import com.kitlisto.shared.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Traduce excepciones a Problem Details. Reglas: sin stacktrace, sin mensajes de excepcion, sin SQL, sin repetir la
 * ruta ni valores enviados por el cliente; la validacion nombra el campo y la restriccion, nunca el valor.
 *
 * <p>No define un handler generico para {@code Exception}: AccessDeniedException/AuthenticationException deben
 * llegar al ExceptionTranslationFilter de Spring Security (401/403). Los errores inesperados terminan en
 * {@link ProblemErrorController} como 500 generico. Los errores de acceso a datos se registran solo con la clase
 * y el SQLState (nunca el mensaje, que puede incluir SQL o valores).
 */
@RestControllerAdvice
class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<Object> notFound(ResourceNotFoundException ex, WebRequest request) {
        return respond(ex, HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND, "Recurso no encontrado",
                "El recurso solicitado no existe.", request);
    }

    @ExceptionHandler(ConflictException.class)
    ResponseEntity<Object> conflict(ConflictException ex, WebRequest request) {
        ProblemDetail problem = ProblemResponses.problem(HttpStatus.CONFLICT, ex.code(), "Conflicto", ex.getMessage());
        ex.properties().forEach(problem::setProperty);
        return handleExceptionInternal(ex, problem, new HttpHeaders(), HttpStatus.CONFLICT, request);
    }

    @ExceptionHandler(InvalidRequestException.class)
    ResponseEntity<Object> invalid(InvalidRequestException ex, WebRequest request) {
        return respond(ex, HttpStatus.BAD_REQUEST, ex.code(), "Solicitud inválida", ex.getMessage(), request);
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Object> dataAccess(DataAccessException ex, WebRequest request) {
        SQLException sql = findSqlException(ex);
        log.error("Error de acceso a datos ({}, SQLState={})", ex.getClass().getSimpleName(),
                sql == null ? "n/a" : sql.getSQLState());
        return respond(ex, HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.INTERNAL_ERROR, "Error interno",
                "Ocurrió un error inesperado.", request);
    }

    private static SQLException findSqlException(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                return sql;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = new ArrayList<>();
        for (ObjectError error : ex.getBindingResult().getAllErrors()) {
            String field = error instanceof FieldError fieldError ? fieldError.getField() : error.getObjectName();
            errors.add(Map.of("field", field, "constraint", String.valueOf(error.getCode())));
        }
        return validationProblem(ex, errors, headers, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            String name = result.getMethodParameter().getParameterName();
            result.getResolvableErrors().forEach(error -> errors.add(Map.of(
                    "field", name == null ? "parameter" : name,
                    "constraint", error.getCodes() == null || error.getCodes().length == 0
                            ? "invalid" : lastSegment(error.getCodes()[error.getCodes().length - 1]))));
        });
        return validationProblem(ex, errors, headers, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        // Incluye propiedades desconocidas (tenantId, ownerId...), JSON mal formado y tipos incorrectos.
        return respond(ex, HttpStatus.BAD_REQUEST, ErrorCodes.BAD_REQUEST, "Solicitud inválida",
                "El cuerpo de la solicitud no es válido o contiene propiedades no permitidas.", request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return respond(ex, HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCodes.UNSUPPORTED_MEDIA_TYPE,
                "Tipo de contenido no soportado", "El tipo de contenido no es compatible con este recurso.", request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMediaTypeNotAcceptable(HttpMediaTypeNotAcceptableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return respond(ex, HttpStatus.NOT_ACCEPTABLE, ErrorCodes.NOT_ACCEPTABLE, "Formato no disponible",
                "Solo se ofrece application/json.", request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpRequestMethodNotSupported(HttpRequestMethodNotSupportedException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        HttpHeaders allow = new HttpHeaders();
        if (ex.getSupportedHttpMethods() != null) {
            allow.setAllow(ex.getSupportedHttpMethods());
        }
        return handleExceptionInternal(ex, ProblemResponses.problem(HttpStatus.METHOD_NOT_ALLOWED,
                ErrorCodes.METHOD_NOT_ALLOWED, "Método no permitido", "El método HTTP no está permitido para este recurso."),
                allow, HttpStatus.METHOD_NOT_ALLOWED, request);
    }

    @Override
    protected ResponseEntity<Object> handleNoResourceFoundException(NoResourceFoundException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return respond(ex, HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND, "Recurso no encontrado",
                "El recurso solicitado no existe.", request);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String property = ex.getPropertyName() == null ? "parámetro" : ex.getPropertyName();
        return respond(ex, HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_FAILED, "Solicitud inválida",
                "El parámetro '" + property + "' tiene un formato inválido.", request);
    }

    /** Respuestas generadas por Spring (400 de parametros, etc.): se les agrega codigo, requestId e instance. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        if (body == null && ex instanceof org.springframework.web.ErrorResponse errorResponse) {
            body = errorResponse.updateAndGetBody(null, request.getLocale());
        }
        if (body instanceof ProblemDetail problem) {
            if (problem.getProperties() == null || !problem.getProperties().containsKey("code")) {
                problem.setProperty("code", ErrorCodes.forStatus(statusCode.value()));
            }
            String requestId = RequestIds.current();
            if (requestId != null) {
                problem.setProperty("requestId", requestId);
                problem.setInstance(URI.create("urn:uuid:" + requestId));
            } else {
                problem.setInstance(URI.create("about:blank"));
            }
        }
        return super.handleExceptionInternal(ex, body, headers, statusCode, request);
    }

    private ResponseEntity<Object> respond(Exception ex, HttpStatus status, String code, String title, String detail,
                                           WebRequest request) {
        return handleExceptionInternal(ex, ProblemResponses.problem(status, code, title, detail), new HttpHeaders(),
                status, request);
    }

    private ResponseEntity<Object> validationProblem(Exception ex, List<Map<String, String>> errors,
            HttpHeaders headers, WebRequest request) {
        ProblemDetail problem = ProblemResponses.problem(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_FAILED,
                "Solicitud inválida", "Uno o más campos no cumplen las restricciones.");
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static String lastSegment(String code) {
        int dot = code.lastIndexOf('.');
        return dot < 0 ? code : code.substring(dot + 1);
    }
}
