package io.github.luminion.velo.autoconfigure;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Date;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 Spring Boot 4 真实 MVC 上下文中的参数格式化、跨域配置和 XSS 清洗。
 *
 * @author luminion
 */
class Boot4MockMvcIntegrationTest {

    @Test
    void shouldBindDateTimeFormatsAndCorsInRealMvcContext() throws Exception {
        SpringApplication application = new SpringApplication(TestApplication.class);
        application.setWebApplicationType(WebApplicationType.SERVLET);
        application.setRegisterShutdownHook(false);

        ConfigurableApplicationContext context = application.run(
                "--spring.main.banner-mode=off",
                "--server.port=0",
                "--velo.banner.enabled=false",
                "--velo.web.cors.enabled=true",
                "--velo.web.cors.allowed-origin-patterns=https://client.example",
                "--velo.web.cors.allow-credentials=false"
        );
        try {
            MockMvc mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).build();

            mockMvc.perform(get("/integration/date-time")
                            .param("date", "2024-01-02 03:04:05")
                            .param("dateOnly", "2024-01-02")
                            .param("formattedDate", "2024/01/02")
                            .param("localDate", "2024-01-02")
                            .param("localTime", "03:04:05")
                            .param("localDateTime", "2024-01-02 03:04:05")
                            .header("Origin", "https://client.example"))
                    .andExpect(status().isOk())
                    .andExpect(content().string("ok"))
                    .andExpect(header().string("Access-Control-Allow-Origin", "https://client.example"));

            mockMvc.perform(get("/integration/date-time")
                            .param("date", "2024-01-02 03:04:05")
                            .param("dateOnly", "2024-01-02")
                            .param("formattedDate", "2024/01/02")
                            .param("localDate", "2026-02-30")
                            .param("localTime", "03:04:05")
                            .param("localDateTime", "2024-01-02 03:04:05"))
                    .andExpect(status().isBadRequest());
        } finally {
            context.close();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "NONE, <query>|<json>",
            "ESCAPE, &lt;query&gt;|&lt;json&gt;"
    })
    void shouldApplyXssStrategyToQueryAndJsonByDefault(String strategy, String expected) throws Exception {
        SpringApplication application = new SpringApplication(TestApplication.class);
        application.setWebApplicationType(WebApplicationType.SERVLET);
        application.setRegisterShutdownHook(false);

        try (ConfigurableApplicationContext context = application.run(
                "--spring.main.banner-mode=off",
                "--server.port=0",
                "--velo.xss.strategy=" + strategy)) {
            MockMvc mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).build();

            mockMvc.perform(post("/integration/xss")
                            .param("query", "<query>")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"text\":\"<json>\"}"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(expected));
        }
    }

    /** 提供启用自动配置并注册测试控制器的应用入口。 */
    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = "org.redisson.spring.starter.RedissonAutoConfigurationV4")
    @Import(TestController.class)
    static class TestApplication {
    }

    /** 声明用于验证参数绑定和 JSON 反序列化的 MVC 端点。 */
    @RestController
    static class TestController {

        /**
         * 回显同一请求中经过 MVC 绑定和 Jackson 反序列化的字符串。
         */
        @PostMapping("/integration/xss")
        String xss(@RequestParam("query") String query, @RequestBody Map<String, String> body) {
            return query + "|" + body.get("text");
        }

        @GetMapping("/integration/date-time")
        String dateTime(@RequestParam("date") Date date,
                        @RequestParam("dateOnly") Date dateOnly,
                        @RequestParam("formattedDate") @DateTimeFormat(pattern = "yyyy/MM/dd") Date formattedDate,
                        @RequestParam("localDate") LocalDate localDate,
                        @RequestParam("localTime") LocalTime localTime,
                        @RequestParam("localDateTime") LocalDateTime localDateTime) {
            return "ok";
        }
    }
}
