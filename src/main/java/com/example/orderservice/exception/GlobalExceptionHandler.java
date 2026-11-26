package com.example.orderservice.exception;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> violations = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> violation(error.getField(), error.getDefaultMessage()))
                .toList();
        return validationResponse(exception, headers, request, violations);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (exception.isForReturnValue()) {
            return handleUnexpectedException(exception, request);
        }
        List<Map<String, String>> violations = new ArrayList<>();
        exception.getParameterValidationResults().forEach(result -> {
            PathVariable pathVariable = result.getMethodParameter()
                    .getParameterAnnotation(PathVariable.class);
            String parameterName = pathVariable != null && !pathVariable.value().isEmpty()
                    ? pathVariable.value() : result.getMethodParameter().getParameterName();
            result.getResolvableErrors().forEach(error -> violations.add(violation(
                    error instanceof FieldError fieldError ? fieldError.getField() : parameterName,
                    error.getDefaultMessage())));
        });
        return validationResponse(exception, headers, request, violations);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST,
                "Malformed or missing request body.", request);
        return handleExceptionInternal(exception, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    @ExceptionHandler(ProductNotFoundException.class)
    public ResponseEntity<Object> handleProductNotFound(
            ProductNotFoundException exception, WebRequest request) {
        return businessResponse(exception, HttpStatus.NOT_FOUND, request);
    }

    @ExceptionHandler(DuplicateSkuException.class)
    public ResponseEntity<Object> handleDuplicateSku(
            DuplicateSkuException exception, WebRequest request) {
        return businessResponse(exception, HttpStatus.CONFLICT, request);
    }

    @ExceptionHandler(InsufficientStockException.class)
    public ResponseEntity<Object> handleInsufficientStock(
            InsufficientStockException exception, WebRequest request) {
        return businessResponse(exception, HttpStatus.CONFLICT, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpectedException(
            Exception exception, WebRequest request) {
        LOGGER.error("Unexpected product API failure", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(problem(HttpStatus.INTERNAL_SERVER_ERROR,
                        "An unexpected error occurred.", request));
    }

    private ResponseEntity<Object> validationResponse(
            Exception exception, HttpHeaders headers, WebRequest request,
            List<Map<String, String>> violations) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Request validation failed.", request);
        problem.setProperty("violations", violations.stream()
                .sorted(Comparator.comparing((Map<String, String> violation) -> violation.get("field"))
                        .thenComparing(violation -> violation.get("message")))
                .toList());
        return handleExceptionInternal(exception, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static Map<String, String> violation(String field, String message) {
        return Map.of("field", field, "message", message);
    }

    private static ResponseEntity<Object> businessResponse(
            RuntimeException exception, HttpStatus status, WebRequest request) {
        return ResponseEntity.status(status).body(problem(status, exception.getMessage(), request));
    }

    private static ProblemDetail problem(HttpStatus status, String detail, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("about:blank"));
        problem.setTitle(status.getReasonPhrase());
        problem.setInstance(URI.create(((ServletWebRequest) request).getRequest().getRequestURI()));
        return problem;
    }
}
