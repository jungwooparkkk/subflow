package com.subflow.global.response;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 모든 REST API 의 공통 응답 형식.
 *
 * <pre>
 * 성공: { "success": true,  "data": { ... } }
 * 실패: { "success": false, "error": { "code": "...", "message": "...", "fieldErrors": [ ... ] } }
 * </pre>
 *
 * 클라이언트(React)는 HTTP 상태 코드와 {@code success} 로 성공 여부를 판단하고,
 * 실패 시 {@code error.code} 로 분기한다. 사람이 읽는 {@code message} 로 분기하지 않는다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(boolean success, T data, ErrorResponse error) {

	public static <T> ApiResponse<T> ok(T data) {
		return new ApiResponse<>(true, data, null);
	}

	/** 돌려줄 데이터가 없는 성공 응답 (예: 로그아웃). */
	public static ApiResponse<Void> ok() {
		return new ApiResponse<>(true, null, null);
	}

	public static ApiResponse<Void> fail(ErrorResponse error) {
		return new ApiResponse<>(false, null, error);
	}
}
