package com.subflow.global.exception;

/**
 * 비즈니스 규칙 위반을 나타내는 예외. (예: 이미 구독 중, 환불 가능 금액 초과)
 *
 * <p>Service 계층은 HTTP 를 모른다. Service 는 {@link ErrorCode} 만 담아 던지고,
 * HTTP 상태 코드와 응답 형식으로 바꾸는 일은 {@link GlobalExceptionHandler} 가 맡는다.
 */
public class BusinessException extends RuntimeException {

	private final ErrorCode errorCode;

	public BusinessException(ErrorCode errorCode) {
		super(errorCode.getMessage());
		this.errorCode = errorCode;
	}

	/** 기본 메시지 대신 상황에 맞는 메시지를 줄 때 사용한다. 민감한 값은 메시지에 넣지 않는다. */
	public BusinessException(ErrorCode errorCode, String message) {
		super(message);
		this.errorCode = errorCode;
	}

	public ErrorCode getErrorCode() {
		return errorCode;
	}
}
