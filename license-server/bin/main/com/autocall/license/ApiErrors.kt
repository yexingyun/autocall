package com.autocall.license

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.util.UUID

class ApiException(
    val code: String,
    val status: HttpStatus,
    override val message: String,
) : RuntimeException(message)

data class ApiError(
    val code: String,
    val message: String,
    val requestId: String,
)

@RestControllerAdvice
class ApiErrorHandler {
    @ExceptionHandler(ApiException::class)
    fun handleApiException(error: ApiException): ResponseEntity<ApiError> =
        ResponseEntity.status(error.status)
            .body(ApiError(error.code, error.message, UUID.randomUUID().toString()))

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(error: MethodArgumentNotValidException): ResponseEntity<ApiError> {
        val message = error.bindingResult.fieldErrors.firstOrNull()?.defaultMessage
            ?: "Request validation failed."
        return ResponseEntity.badRequest()
            .body(ApiError("INVALID_REQUEST", message, UUID.randomUUID().toString()))
    }

    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDenied(error: AccessDeniedException): ResponseEntity<ApiError> =
        ResponseEntity.status(HttpStatus.FORBIDDEN)
            .body(ApiError("FORBIDDEN", "You do not have permission to perform this action.", UUID.randomUUID().toString()))

    @ExceptionHandler(DataIntegrityViolationException::class)
    fun handleConflict(error: DataIntegrityViolationException): ResponseEntity<ApiError> =
        ResponseEntity.status(HttpStatus.CONFLICT)
            .body(ApiError("RESOURCE_CONFLICT", "The requested change conflicts with existing data.", UUID.randomUUID().toString()))
}
