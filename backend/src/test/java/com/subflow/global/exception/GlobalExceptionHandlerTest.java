package com.subflow.global.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.subflow.global.response.ApiResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 공통 응답 형식과 예외 처리 검증.
 *
 * <p>Spring 컨텍스트(DB, Security)를 띄우지 않는 standalone MockMvc 로 Controller + ControllerAdvice 만 검사한다.
 * 그래서 빠르고, DB 가 없어도 실행된다.
 */
class GlobalExceptionHandlerTest {

	private final JsonMapper jsonMapper = JsonMapper.builder().build();
	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
	}

	@Test
	@DisplayName("성공: success=true, data 포함, error 필드는 생략")
	void success() throws Exception {
		MvcResult result = mockMvc.perform(get("/test/ok")).andReturn();

		JsonNode body = body(result);
		assertThat(result.getResponse().getStatus()).isEqualTo(200);
		assertThat(body.path("success").asBoolean()).isTrue();
		assertThat(body.path("data").asString()).isEqualTo("hello");
		assertThat(body.has("error")).isFalse();
	}

	@Test
	@DisplayName("비즈니스 예외: ErrorCode 의 HTTP 상태와 코드로 응답")
	void businessException() throws Exception {
		MvcResult result = mockMvc.perform(get("/test/business")).andReturn();

		JsonNode body = body(result);
		assertThat(result.getResponse().getStatus()).isEqualTo(404);
		assertThat(body.path("success").asBoolean()).isFalse();
		assertThat(body.has("data")).isFalse();
		assertThat(body.path("error").path("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
	}

	@Test
	@DisplayName("입력값 검증 실패: 400, 필드별 사유 포함, 사용자가 보낸 값은 노출하지 않음")
	void validationFailure() throws Exception {
		String json = """
				{"name": "", "email": "my-secret-value"}
				""";
		MvcResult result = mockMvc.perform(post("/test/validation")
				.contentType(MediaType.APPLICATION_JSON)
				.content(json)).andReturn();

		JsonNode body = body(result);
		assertThat(result.getResponse().getStatus()).isEqualTo(400);
		assertThat(body.path("error").path("code").asString()).isEqualTo("INVALID_INPUT");
		JsonNode fieldErrors = body.path("error").path("fieldErrors");
		assertThat(fieldErrors.size()).isEqualTo(2);
		assertThat(fieldErrors.toString()).contains("\"name\"", "\"email\"");
		assertThat(raw(result)).doesNotContain("my-secret-value");
	}

	@Test
	@DisplayName("JSON 문법 오류: 400 INVALID_REQUEST_BODY")
	void malformedJson() throws Exception {
		MvcResult result = mockMvc.perform(post("/test/validation")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{ not json")).andReturn();

		assertThat(result.getResponse().getStatus()).isEqualTo(400);
		assertThat(body(result).path("error").path("code").asString()).isEqualTo("INVALID_REQUEST_BODY");
	}

	@Test
	@DisplayName("지원하지 않는 메서드: 405 METHOD_NOT_ALLOWED")
	void methodNotAllowed() throws Exception {
		MvcResult result = mockMvc.perform(post("/test/ok")).andReturn();

		assertThat(result.getResponse().getStatus()).isEqualTo(405);
		assertThat(body(result).path("error").path("code").asString()).isEqualTo("METHOD_NOT_ALLOWED");
	}

	@Test
	@DisplayName("예상하지 못한 예외: 500, 내부 메시지는 응답에 노출하지 않음")
	void unexpectedException() throws Exception {
		MvcResult result = mockMvc.perform(get("/test/unexpected")).andReturn();

		assertThat(result.getResponse().getStatus()).isEqualTo(500);
		assertThat(body(result).path("error").path("code").asString()).isEqualTo("INTERNAL_SERVER_ERROR");
		assertThat(raw(result)).doesNotContain("internal-detail-db-password");
	}

	private JsonNode body(MvcResult result) throws Exception {
		return jsonMapper.readTree(raw(result));
	}

	private static String raw(MvcResult result) throws Exception {
		return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
	}

	record TestRequest(@NotBlank String name, @Email String email) {
	}

	@RestController
	static class TestController {

		@GetMapping("/test/ok")
		ApiResponse<String> ok() {
			return ApiResponse.ok("hello");
		}

		@GetMapping("/test/business")
		ApiResponse<Void> business() {
			throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
		}

		@PostMapping("/test/validation")
		ApiResponse<Void> validation(@Valid @RequestBody TestRequest request) {
			return ApiResponse.ok();
		}

		@GetMapping("/test/unexpected")
		ApiResponse<Void> unexpected() {
			throw new IllegalStateException("internal-detail-db-password");
		}
	}
}
