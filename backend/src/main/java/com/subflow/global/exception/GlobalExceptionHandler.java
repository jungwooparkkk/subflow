package com.subflow.global.exception;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.subflow.global.response.ApiResponse;
import com.subflow.global.response.ErrorResponse;
import com.subflow.global.response.ErrorResponse.FieldErrorDetail;

/**
 * Controller 에서 던져진 예외를 공통 응답 형식({@link ApiResponse})으로 바꾼다.
 *
 * <p>원칙
 * <ul>
 *   <li>예상한 오류(입력값, 비즈니스 규칙)는 4xx 와 구체적인 코드로 응답한다.</li>
 *   <li>예상하지 못한 오류는 500 으로 응답하고, 내부 메시지·스택 트레이스는 응답에 넣지 않고 로그에만 남긴다.</li>
 * </ul>
 *
 * <p>참고: Spring Security 필터에서 발생하는 401/403 은 Controller 에 도달하기 전이라 여기서 잡히지 않는다.
 * 2주 차 JWT 인증 구현 시 AuthenticationEntryPoint / AccessDeniedHandler 에서 같은 형식으로 응답하게 만든다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	/** 비즈니스 규칙 위반: Service 가 지정한 ErrorCode 그대로 응답한다. */
	@ExceptionHandler(BusinessException.class)
	public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException e) {
		ErrorCode code = e.getErrorCode();
		log.info("비즈니스 예외: code={}, message={}", code, e.getMessage());
		return toResponse(code, ErrorResponse.of(code, e.getMessage()));
	}

	/** @Valid @RequestBody 검증 실패: 어떤 필드가 왜 틀렸는지 함께 돌려준다. */
	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiResponse<Void>> handleBodyValidation(MethodArgumentNotValidException e) {
		List<FieldErrorDetail> fieldErrors = e.getBindingResult().getFieldErrors().stream()
				.map(GlobalExceptionHandler::toDetail)
				.toList();
		return toResponse(ErrorCode.INVALID_INPUT, ErrorResponse.of(ErrorCode.INVALID_INPUT, fieldErrors));
	}

	/** @PathVariable, @RequestParam 등에 붙인 제약조건 검증 실패. */
	@ExceptionHandler(HandlerMethodValidationException.class)
	public ResponseEntity<ApiResponse<Void>> handleMethodValidation(HandlerMethodValidationException e) {
		return toResponse(ErrorCode.INVALID_INPUT, ErrorResponse.of(ErrorCode.INVALID_INPUT));
	}

	/** 숫자 자리에 문자가 오는 등 타입 변환 실패. */
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
		String message = "'" + e.getName() + "' 값의 형식이 올바르지 않습니다.";
		return toResponse(ErrorCode.INVALID_INPUT, ErrorResponse.of(ErrorCode.INVALID_INPUT, message));
	}

	/** 필수 요청 파라미터·헤더 누락. (예: 결제 API 의 Idempotency-Key 헤더) */
	@ExceptionHandler(ServletRequestBindingException.class)
	public ResponseEntity<ApiResponse<Void>> handleBinding(ServletRequestBindingException e) {
		return toResponse(ErrorCode.INVALID_INPUT, ErrorResponse.of(ErrorCode.INVALID_INPUT, e.getMessage()));
	}

	/** JSON 문법 오류, 타입이 맞지 않는 필드 등 본문을 읽을 수 없는 경우. */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ApiResponse<Void>> handleNotReadable(HttpMessageNotReadableException e) {
		return toResponse(ErrorCode.INVALID_REQUEST_BODY, ErrorResponse.of(ErrorCode.INVALID_REQUEST_BODY));
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
		return toResponse(ErrorCode.METHOD_NOT_ALLOWED, ErrorResponse.of(ErrorCode.METHOD_NOT_ALLOWED));
	}

	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ApiResponse<Void>> handleNoResource(NoResourceFoundException e) {
		return toResponse(ErrorCode.RESOURCE_NOT_FOUND, ErrorResponse.of(ErrorCode.RESOURCE_NOT_FOUND));
	}

	/** 예상하지 못한 모든 예외: 원인은 로그에만 남기고, 응답에는 일반 메시지만 준다. */
	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e) {
		log.error("처리되지 않은 예외", e);
		return toResponse(ErrorCode.INTERNAL_SERVER_ERROR, ErrorResponse.of(ErrorCode.INTERNAL_SERVER_ERROR));
	}

	private static ResponseEntity<ApiResponse<Void>> toResponse(ErrorCode code, ErrorResponse body) {
		return ResponseEntity.status(code.getStatus()).body(ApiResponse.fail(body));
	}

	private static FieldErrorDetail toDetail(FieldError fieldError) {
		String reason = fieldError.getDefaultMessage() != null ? fieldError.getDefaultMessage() : "올바르지 않은 값입니다.";
		return new FieldErrorDetail(fieldError.getField(), reason);
	}
}
