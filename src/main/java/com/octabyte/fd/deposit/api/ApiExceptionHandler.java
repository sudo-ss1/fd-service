package com.octabyte.fd.deposit.api;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.octabyte.fd.deposit.api.ApiDtos.ErrorResponse;
import com.octabyte.fd.deposit.api.ApiDtos.FieldError;
import com.octabyte.fd.deposit.api.ApiDtos.RejectType;
import com.octabyte.fd.deposit.service.BankFailureException;
import com.octabyte.fd.deposit.service.DepositNotFoundException;
import com.octabyte.fd.deposit.support.TransactionRefGenerator;
import com.fasterxml.jackson.databind.JsonMappingException;

/** Turns every error into the one error shape: reasonCode, message, rejectType, transactionRef, errors. */
@RestControllerAdvice
class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(RequestValidationException.class)
    ResponseEntity<ErrorResponse> invalidRequest(RequestValidationException e, HttpServletRequest request) {
        return error(request, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request is invalid",
                RejectType.HARD, null, e.errors());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> unreadableBody(HttpMessageNotReadableException e, HttpServletRequest request) {
        // Report which field had the wrong type, but never echo the value back (it could be an account number).
        FieldError fieldError = new FieldError("body", "must be valid JSON");
        if (e.getCause() instanceof JsonMappingException mapping && !mapping.getPath().isEmpty()) {
            String field = mapping.getPath().get(mapping.getPath().size() - 1).getFieldName();
            if (field != null) {
                fieldError = new FieldError(field, "has the wrong type");
            }
        }
        return error(request, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request is invalid",
                RejectType.HARD, null, List.of(fieldError));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorResponse> unsupportedMediaType(HttpServletRequest request) {
        return error(request, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                "Content-Type must be application/json", RejectType.HARD, null, List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> methodNotAllowed(HttpServletRequest request) {
        return error(request, HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "Method not allowed",
                RejectType.HARD, null, List.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorResponse> noSuchPath(HttpServletRequest request) {
        return error(request, HttpStatus.NOT_FOUND, "NOT_FOUND", "No such endpoint", RejectType.HARD, null, List.of());
    }

    @ExceptionHandler(DepositNotFoundException.class)
    ResponseEntity<ErrorResponse> depositNotFound(DepositNotFoundException e, HttpServletRequest request) {
        // Echo the reference only if it has our format: a caller could paste anything into the path.
        String ref = TransactionRefGenerator.isWellFormed(e.transactionRef()) ? e.transactionRef() : null;
        return error(request, HttpStatus.NOT_FOUND, "TRANSACTION_NOT_FOUND", "No deposit with this transactionRef",
                RejectType.HARD, ref, List.of());
    }

    @ExceptionHandler(BankFailureException.class)
    ResponseEntity<ErrorResponse> bankFailure(BankFailureException e, HttpServletRequest request) {
        if (e.kind() == BankFailureException.Kind.BAD_RESPONSE) {
            log.warn("Unexpected bank response transactionRef={} detail={}", e.transactionRef(),
                    e.getCause() != null ? e.getCause().getMessage() : "-");
            return error(request, HttpStatus.BAD_GATEWAY, "BANK_ERROR", "Unexpected response from bank system",
                    RejectType.SOFT, e.transactionRef(), List.of());
        }
        ResponseEntity<ErrorResponse> response = error(request, HttpStatus.SERVICE_UNAVAILABLE, "BANK_UNAVAILABLE",
                "Bank system is unavailable", RejectType.SOFT, e.transactionRef(), List.of());
        if (e.retryAfter() != null) {
            return ResponseEntity.status(response.getStatusCode())
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, e.retryAfter().toSeconds())))
                    .body(response.getBody());
        }
        return response;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> unexpected(Exception e, HttpServletRequest request) {
        // Type only: an unknown exception's message could carry request data.
        log.error("Unhandled error type={}", e.getClass().getName());
        return error(request, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected error",
                RejectType.SOFT, null, List.of());
    }

    private static ResponseEntity<ErrorResponse> error(HttpServletRequest request, HttpStatus status,
                                                       String reasonCode, String message, RejectType rejectType,
                                                       String transactionRef, List<FieldError> errors) {
        RequestLogContext.record(request, transactionRef, reasonCode);
        return ResponseEntity.status(status)
                .body(new ErrorResponse(reasonCode, message, rejectType, transactionRef, errors));
    }
}
