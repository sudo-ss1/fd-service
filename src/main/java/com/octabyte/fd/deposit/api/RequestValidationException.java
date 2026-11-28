package com.octabyte.fd.deposit.api;

import java.util.List;

import com.octabyte.fd.deposit.api.ApiDtos.FieldError;

class RequestValidationException extends RuntimeException {

    private final List<FieldError> errors;

    RequestValidationException(List<FieldError> errors) {
        super("Request is invalid", null, false, false);
        this.errors = List.copyOf(errors);
    }

    List<FieldError> errors() {
        return errors;
    }
}
