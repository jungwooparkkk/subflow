package com.subflow.global.response;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import com.subflow.global.exception.ErrorCode;

/**
 * 실패 응답의 본문.
 *
 * @param code        클라이언트가 분기에 쓰는 고정 오류 코드 ({@link ErrorCode} 이름)
 * @param message     사람이 읽는 설명
 * @param fieldErrors 입력값 검증 실패 시 필드별 사유 (없으면 JSON 에서 생략)
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ErrorResponse(String code, String message, List<FieldErrorDetail> fieldErrors) {

	public static ErrorResponse of(ErrorCode errorCode) {
		return new ErrorResponse(errorCode.name(), errorCode.getMessage(), List.of());
	}

	public static ErrorResponse of(ErrorCode errorCode, String message) {
		return new ErrorResponse(errorCode.name(), message, List.of());
	}

	public static ErrorResponse of(ErrorCode errorCode, List<FieldErrorDetail> fieldErrors) {
		return new ErrorResponse(errorCode.name(), errorCode.getMessage(), List.copyOf(fieldErrors));
	}

	/**
	 * 필드별 검증 실패 사유.
	 * 보안상 사용자가 보낸 값(rejectedValue)은 응답에 넣지 않는다. 비밀번호 같은 값이 그대로 노출될 수 있기 때문이다.
	 */
	public record FieldErrorDetail(String field, String reason) {
	}
}
