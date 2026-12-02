package com.wages.payroll.api.error;

import java.sql.SQLException;

import org.postgresql.util.PSQLException;
import com.wages.payroll.crypto.DecryptionFailedException;
import org.postgresql.util.ServerErrorMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * RFC 9457 problem responses. Database rule violations (CHECK, UNIQUE, FK, and our trigger
 * guards such as 4-eyes or locked periods) become 409 with the rule name, never a 500.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ProblemDetail handleApi(ApiException e) {
        return ProblemDetail.forStatusAndDetail(e.status(), e.getMessage());
    }

    @ExceptionHandler(DecryptionFailedException.class)
    ProblemDetail handleDecryption(DecryptionFailedException e) {
        log.error("SECURITY: encrypted field failed integrity check (possible tampering or key mismatch)", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Stored data failed an integrity check. The incident has been logged.");
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail handleOptimisticLock(OptimisticLockingFailureException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "This record was changed by someone else. Reload it and try again.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail handleIntegrity(DataIntegrityViolationException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, describe(e));
        ServerErrorMessage server = serverMessage(e);
        if (server != null && server.getConstraint() != null) {
            problem.setProperty("constraint", server.getConstraint());
        }
        return problem;
    }

    private static String describe(DataIntegrityViolationException e) {
        ServerErrorMessage server = serverMessage(e);
        if (server == null) {
            log.warn("integrity violation without server detail", e);
            return "The change violates a data rule.";
        }
        String state = server.getSQLState();
        if (server.getConstraint() != null) {
            String kind = switch (state == null ? "" : state) {
                case "23505" -> "Duplicate value";
                case "23503" -> "Referenced record does not exist or is still in use";
                case "23514" -> "Value not allowed";
                case "23P01" -> "Overlaps an existing record";
                default -> "Data rule violated";
            };
            return kind + " (" + server.getConstraint() + ")";
        }
        // Messages raised by our own trigger guards are written for users (no data leakage).
        return server.getMessage();
    }

    private static ServerErrorMessage serverMessage(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
                return psql.getServerErrorMessage();
            }
            if (t instanceof SQLException sql && sql.getNextException() instanceof PSQLException next
                    && next.getServerErrorMessage() != null) {
                return next.getServerErrorMessage();
            }
        }
        return null;
    }
}
