package com.smartparking.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * 只认契约的 HTTP 客户端：统一信封 {@code {code, message, data}}，Bearer token。
 * 一个实例对应一个身份（某个小程序用户或后台账号），{@link #as(String)} 换 token。
 */
final class Api {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final String root;
    private final String token;

    private Api(String root, String token) {
        this.root = root;
        this.token = token;
    }

    static Api app(E2eConfig config) {
        return new Api(config.baseUrl() + "/api/app", null);
    }

    static Api admin(E2eConfig config) {
        return new Api(config.baseUrl() + "/api/admin", null);
    }

    Api as(String newToken) {
        return new Api(root, newToken);
    }

    Response get(String path) {
        return send("GET", path, null);
    }

    Response post(String path, Object body) {
        return send("POST", path, body);
    }

    Response put(String path, Object body) {
        return send("PUT", path, body);
    }

    private Response send(String method, String path, Object body) {
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(root + path))
                    .timeout(Duration.ofSeconds(20))
                    .header("Accept", "application/json");
            if (token != null) {
                req.header("Authorization", "Bearer " + token);
            }
            if (body == null) {
                req.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                req.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            }
            HttpResponse<String> res = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode json = res.body().isBlank() ? JSON.nullNode() : JSON.readTree(res.body());
            return new Response(method + " " + path, res.statusCode(), json);
        } catch (IOException e) {
            throw new UncheckedIOException(method + " " + path, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    record Response(String call, int status, JsonNode body) {

        int code() {
            return body.path("code").asInt(-1);
        }

        /** 断言成功并返回 {@code data} */
        JsonNode ok() {
            assertThat(code()).as("%s → HTTP %d %s", call, status, body).isZero();
            return body.path("data");
        }

        /** 断言为契约里的某个错误码 */
        Response fails(int expectedCode) {
            assertThat(code()).as("%s → HTTP %d %s", call, status, body).isEqualTo(expectedCode);
            assertThat(status).as("%s 的 HTTP 状态", call).isBetween(400, 499);
            return this;
        }
    }
}
