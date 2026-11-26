package com.example.orderservice.exception;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {
    private static final String VALIDATION_DETAIL = "Request validation failed";
    private static final String UNEXPECTED_DETAIL = "An unexpected error occurred";

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        List<ValidationError> errors = exception.getBindingResult().getAllErrors().stream()
                .map(error -> new ValidationError(
                        error instanceof FieldError fieldError ? fieldError.getField() : "request",
                        resolveMessage(error)))
                .toList();
        return validationResponse(errors, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (exception.isForReturnValue()) {
            return problemResponse(HttpStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_DETAIL, request);
        }
        List<ValidationError> errors = new ArrayList<>();
        exception.getParameterValidationResults().forEach(result -> {
            String parameter = result.getMethodParameter().getParameterName();
            String field = parameter == null ? "request" : parameter;
            result.getResolvableErrors().forEach(error -> errors.add(new ValidationError(
                    error instanceof FieldError fieldError ? fieldError.getField() : field,
                    resolveMessage(error))));
        });
        return validationResponse(errors, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return problemResponse(
                HttpStatus.BAD_REQUEST, "Malformed or missing JSON request body", request);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return problemResponse(HttpStatus.BAD_REQUEST, "Invalid request parameter", request);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Object> handleConstraintViolation(
            ConstraintViolationException exception, WebRequest request) {
        List<ValidationError> errors = exception.getConstraintViolations().stream()
                .map(violation -> new ValidationError(
                        propertyField(violation.getPropertyPath()), violation.getMessage()))
                .toList();
        return validationResponse(errors, request);
    }

    @ExceptionHandler(InvalidOrderException.class)
    public ResponseEntity<Object> handleInvalidOrder(
            InvalidOrderException exception, WebRequest request) {
        return problemResponse(HttpStatus.BAD_REQUEST,
                "Calculated totalAmount exceeds the supported maximum", request);
    }

    @ExceptionHandler(OrderNotFoundException.class)
    public ResponseEntity<Object> handleOrderNotFound(
            OrderNotFoundException exception, WebRequest request) {
        return problemResponse(HttpStatus.NOT_FOUND, exception.getMessage(), request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Object> handleDataIntegrity(
            DataIntegrityViolationException exception, WebRequest request) {
        return problemResponse(HttpStatus.CONFLICT,
                "Order could not be persisted due to a data integrity conflict", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpected(Exception exception, WebRequest request) {
        return problemResponse(HttpStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_DETAIL, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            body = problem(HttpStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_DETAIL, request);
        }
        return super.handleExceptionInternal(exception, body, headers, status, request);
    }

    private ResponseEntity<Object> validationResponse(List<ValidationError> errors, WebRequest request) {
        ProblemDetail body = problem(HttpStatus.BAD_REQUEST, VALIDATION_DETAIL, request);
        body.setProperty("errors", errors.stream()
                .distinct()
                .sorted(Comparator.comparing(ValidationError::field).thenComparing(ValidationError::message))
                .toList());
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }

    private ResponseEntity<Object> problemResponse(HttpStatus status, String detail, WebRequest request) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(status, detail, request));
    }

    private ProblemDetail problem(HttpStatus status, String detail, WebRequest request) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setType(URI.create("about:blank"));
        body.setInstance(URI.create(((ServletWebRequest) request).getRequest().getRequestURI()));
        return body;
    }

    private String resolveMessage(MessageSourceResolvable error) {
        return getMessageSource().getMessage(error, LocaleContextHolder.getLocale());
    }

    private String propertyField(Path path) {
        String parameter = "request";
        StringBuilder field = new StringBuilder();
        for (Path.Node node : path) {
            if (node.getKind() == ElementKind.PARAMETER) {
                parameter = node.getName();
            } else if (node.getKind() == ElementKind.PROPERTY
                    || node.getKind() == ElementKind.CONTAINER_ELEMENT) {
                if (node.isInIterable() && node.getIndex() != null) {
                    field.append('[').append(node.getIndex()).append(']');
                }
                if (node.getKind() == ElementKind.PROPERTY) {
                    if (!field.isEmpty()) {
                        field.append('.');
                    }
                    field.append(node.getName());
                }
            }
        }
        return field.isEmpty() ? parameter : field.toString();
    }

    private record ValidationError(String field, String message) {
    }
}
