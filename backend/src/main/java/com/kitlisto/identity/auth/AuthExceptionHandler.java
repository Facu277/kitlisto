package com.kitlisto.identity.auth;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errores de login: 401 identico para cualquier credencial invalida, 429 con Retry-After y 503 por saturacion. */
@RestControllerAdvice(assignableTypes = AuthController.class)
class AuthExceptionHandler {

    @ExceptionHandler(InvalidCredentialsException.class)
    ResponseEntity<ProblemDetail> invalidCredentials() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ProblemResponses.problem(HttpStatus.UNAUTHORIZED, ErrorCodes.AUTH_INVALID_CREDENTIALS,
                        "Credenciales inválidas", "Credenciales inválidas."));
    }

    @ExceptionHandler(MfaRequiredException.class)
    ResponseEntity<ProblemDetail> mfaRequired() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ProblemResponses.problem(HttpStatus.UNAUTHORIZED, ErrorCodes.AUTH_MFA_REQUIRED,
                        "Falta el código de verificación", "Ingresá el código de tu app autenticadora."));
    }

    @ExceptionHandler(TooManyAttemptsException.class)
    ResponseEntity<ProblemDetail> tooMany(TooManyAttemptsException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(ex.retryAfterSeconds()))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ProblemResponses.problem(HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.AUTH_RATE_LIMITED,
                        "Demasiados intentos", "Demasiados intentos de inicio de sesión. Intente más tarde."));
    }

    @ExceptionHandler(AuthBusyException.class)
    ResponseEntity<ProblemDetail> busy() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "1")
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ProblemResponses.problem(HttpStatus.SERVICE_UNAVAILABLE, ErrorCodes.SERVICE_BUSY,
                        "Servicio ocupado", "El servicio está ocupado. Intente nuevamente."));
    }
}
