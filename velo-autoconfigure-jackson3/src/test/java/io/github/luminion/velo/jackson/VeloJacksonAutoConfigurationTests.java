package io.github.luminion.velo.jackson;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.github.luminion.velo.VeloProperties;
import io.github.luminion.velo.jackson.annotation.JsonDecode;
import io.github.luminion.velo.jackson.annotation.JsonEncode;
import io.github.luminion.velo.jackson.annotation.JsonEnum;
import io.github.luminion.velo.spi.JsonProcessorProvider;
import io.github.luminion.velo.xss.XssCleaner;
import io.github.luminion.velo.xss.XssIgnore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.serializer.RedisSerializer;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.PropertyNamingStrategy;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/** 覆盖 Jackson 3 自动配置的日期、数字、枚举及字符串处理行为。 */
class VeloJacksonAutoConfigurationTests {

    /** 同时加载 JSON 与 Redis 序列化自动配置的测试上下文。 */
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    VeloJacksonAutoConfiguration.class, VeloRedisJsonAutoConfiguration.class));

    @Test
    void shouldKeepTheSharedCacheSerializerWhenRedisTemplatesAreDisabled() {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .withPropertyValues("velo.redis.enabled=false")
                .run(context -> assertThat(context).hasSingleBean(RedisSerializer.class));
    }

    @Test
    void shouldSkipCustomizerWhenBootJacksonCustomizerIsAbsent() {
        new ApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader(JsonMapperBuilderCustomizer.class))
                .withConfiguration(AutoConfigurations.of(VeloJacksonAutoConfiguration.class))
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean("jsonMapperBuilderCustomizer"));
    }

    @Test
    void shouldSerializeLongAsStringAndSerializeBigDecimalAsStringByDefault() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    String json = mapper.writeValueAsString(new SamplePayload(
                            1L,
                            9007199254740992L,
                            new BigDecimal("1234567890.123456789"),
                            0.125D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10)));
                    JsonNode tree = mapper.readTree(json);

                    assertThat(tree.get("id").isTextual()).isTrue();
                    assertThat(tree.get("id").textValue()).isEqualTo("1");
                    assertThat(tree.get("unsafeId").isTextual()).isTrue();
                    assertThat(tree.get("unsafeId").textValue()).isEqualTo("9007199254740992");
                    assertThat(tree.get("amount").isTextual()).isTrue();
                    assertThat(tree.get("amount").textValue()).isEqualTo("1234567890.123456789");
                    assertThat(json).contains("\"ratio\":0.125");
                    assertThat(json).doesNotContain("\"ratio\":\"");
                    assertThat(json).contains("\"score\":0.25");
                    assertThat(json).doesNotContain("\"score\":\"");
                    assertThat(json).contains("\"createdAt\":\"2026-03-31 08:09:10\"");
                    assertThat(context).hasSingleBean(RedisSerializer.class);
                });
    }

    @Test
    void shouldSerializeBigIntegerAsStringUnconditionallyEvenForSmallValues() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    // 小值 BigInteger 也应转字符串，保证与 Long 行为一致、契约稳定
                    JsonNode small = mapper.readTree(mapper.writeValueAsString(
                            new BigIntegerPayload(java.math.BigInteger.valueOf(5))));
                    assertThat(small.get("value").isTextual()).isTrue();
                    assertThat(small.get("value").textValue()).isEqualTo("5");

                    JsonNode large = mapper.readTree(mapper.writeValueAsString(
                            new BigIntegerPayload(new java.math.BigInteger("100000000000000000000"))));
                    assertThat(large.get("value").isTextual()).isTrue();
                    assertThat(large.get("value").textValue()).isEqualTo("100000000000000000000");
                });
    }

    @Test
    void shouldAllowDisablingLongStringSerialization() throws Exception {
        VeloProperties properties = new VeloProperties();
        properties.getJackson().setSerializeLongAsString(false);

        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new SamplePayload(
                            1L,
                            9007199254740992L,
                            new BigDecimal("123.45"),
                            0.5D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10))));

                    assertThat(tree.get("id").isNumber()).isTrue();
                    assertThat(tree.get("id").longValue()).isEqualTo(1L);
                    assertThat(tree.get("unsafeId").isNumber()).isTrue();
                    assertThat(tree.get("unsafeId").longValue()).isEqualTo(9007199254740992L);
                });
    }

    @Test
    void shouldAllowDisablingBigDecimalStringSerialization() throws Exception {
        VeloProperties properties = new VeloProperties();
        properties.getJackson().setSerializeBigDecimalAsString(false);

        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new SamplePayload(
                            1L,
                            9007199254740992L,
                            new BigDecimal("123.45"),
                            0.5D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10))));

                    assertThat(tree.get("amount").isNumber()).isTrue();
                    assertThat(tree.get("amount").decimalValue()).isEqualByComparingTo(new BigDecimal("123.45"));
                });
    }

    @Test
    void shouldKeepBigDecimalTrailingZerosByDefault() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new SamplePayload(
                            1L,
                            9007199254740992L,
                            new BigDecimal("123.4500"),
                            0.5D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10))));

                    assertThat(tree.get("amount").textValue()).isEqualTo("123.4500");
                });
    }

    @Test
    void shouldStripBigDecimalTrailingZerosWhenSerializingAsString() throws Exception {
        VeloProperties properties = new VeloProperties();
        properties.getJackson().setBigDecimalStripTrailingZeros(true);

        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new SamplePayload(
                            1L,
                            9007199254740992L,
                            new BigDecimal("123.4500"),
                            0.5D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10))));

                    assertThat(tree.get("amount").isTextual()).isTrue();
                    assertThat(tree.get("amount").textValue()).isEqualTo("123.45");
                });
    }

    @Test
    void shouldStripBigDecimalTrailingZerosWhenSerializingAsNumber() throws Exception {
        VeloProperties properties = new VeloProperties();
        properties.getJackson().setSerializeBigDecimalAsString(false);
        properties.getJackson().setBigDecimalStripTrailingZeros(true);

        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    String json = mapper.writeValueAsString(new SamplePayload(
                            1L,
                            9007199254740992L,
                            new BigDecimal("123.4500"),
                            0.5D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10)));
                    JsonNode tree = mapper.readTree(json);

                    assertThat(tree.get("amount").isNumber()).isTrue();
                    assertThat(tree.get("amount").decimalValue()).isEqualByComparingTo(new BigDecimal("123.45"));
                    assertThat(json).contains("\"amount\":123.45");
                });
    }

    @Test
    void shouldSerializeScientificBigDecimalAsPlainTextByDefault() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new ScientificAmountPayload(
                            new BigDecimal("1E+3"))));

                    assertThat(tree.get("amount").isTextual()).isTrue();
                    assertThat(tree.get("amount").textValue()).isEqualTo("1000");
                });
    }

    @Test
    void shouldStillSerializeScientificBigDecimalAsPlainTextWhenSpringPlainFeatureIsEnabled() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper.Builder builder = JsonMapper.builder();
                    context.getBeansOfType(JsonMapperBuilderCustomizer.class)
                            .values()
                            .forEach(customizer -> customizer.customize(builder));
                    builder.enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN);
                    JsonMapper mapper = builder.build();
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new ScientificAmountPayload(
                            new BigDecimal("1E+3"))));

                    assertThat(tree.get("amount").isTextual()).isTrue();
                    assertThat(tree.get("amount").textValue()).isEqualTo("1000");
                });
    }

    @Test
    void shouldSerializeFloatingPointValuesAsStringWhenConfigured() throws Exception {
        VeloProperties properties = new VeloProperties();
        properties.getJackson().setSerializeFloatingAsString(true);

        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    String json = mapper.writeValueAsString(new SamplePayload(
                            1L,
                            9007199254740992L,
                            new BigDecimal("123.45"),
                            0.5D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10)));
                    JsonNode tree = mapper.readTree(json);

                    assertThat(tree.get("id").isTextual()).isTrue();
                    assertThat(tree.get("id").textValue()).isEqualTo("1");
                    assertThat(json).contains("\"unsafeId\":\"9007199254740992\"");
                    assertThat(json).contains("\"amount\":\"123.45\"");
                    assertThat(json).contains("\"ratio\":\"0.5\"");
                    assertThat(json).contains("\"score\":\"0.25\"");
                });
    }

    @Test
    void shouldAllowDisablingJacksonDateTimeCustomization() {
        VeloProperties properties = new VeloProperties();
        properties.getJackson().setDateTimeEnabled(false);

        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    String json = mapper.writeValueAsString(new SamplePayload(
                            1L,
                            2L,
                            new BigDecimal("123.45"),
                            0.5D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10)));

                    assertThat(json).doesNotContain("\"createdAt\":\"2026-03-31 08:09:10\"");
                });
    }

    @Test
    void shouldIgnoreInvalidDateTimePatternsWhenJacksonDateTimeCustomizationDisabled() throws Exception {
        VeloProperties properties = new VeloProperties();
        properties.getJackson().setDateTimeEnabled(false);
        properties.getDateTimeFormat().setDateTime("invalid[");
        properties.getDateTimeFormat().setDate("invalid[");
        properties.getDateTimeFormat().setTime("invalid[");

        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    String json = mapper.writeValueAsString(new SamplePayload(
                            1L,
                            2L,
                            new BigDecimal("123.45"),
                            0.5D,
                            0.25F,
                            LocalDateTime.of(2026, 3, 31, 8, 9, 10)));

                    assertThat(json).contains("\"createdAt\":\"2026-03-31T08:09:10\"");
                    assertThat(json).doesNotContain("\"createdAt\":\"2026-03-31 08:09:10\"");
                });
    }

    @Test
    void shouldUseFlexibleDefaultDateFormatAndHonorJsonFormat() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    DatePayload payload = mapper.readValue(
                            "{\"dateOnly\":\"2024-01-02\",\"dateTime\":\"2024-01-02 03:04:05\","
                                    + "\"annotatedDate\":\"2024/03/31\","
                                    + "\"annotatedDateTime\":\"2024/03/31 08:09\"}",
                            DatePayload.class);

                    ZoneId defaultZone = ZoneId.of("GMT+8");
                    assertThat(payload.getDateOnly()).isEqualTo(Date.from(
                            LocalDate.of(2024, 1, 2).atStartOfDay(defaultZone).toInstant()));
                    assertThat(payload.getDateTime()).isEqualTo(Date.from(
                            LocalDateTime.of(2024, 1, 2, 3, 4, 5).atZone(defaultZone).toInstant()));
                    assertThat(payload.getAnnotatedDate()).isEqualTo(Date.from(
                            LocalDate.of(2024, 3, 31).atStartOfDay(ZoneOffset.UTC).toInstant()));
                    assertThat(payload.getAnnotatedDateTime()).isEqualTo(LocalDateTime.of(2024, 3, 31, 8, 9));

                    String json = mapper.writeValueAsString(payload);
                    assertThat(json).contains("\"dateOnly\":\"2024-01-02 00:00:00\"");
                    assertThat(json).contains("\"dateTime\":\"2024-01-02 03:04:05\"");
                    assertThat(json).contains("\"annotatedDate\":\"2024/03/31\"");
                    assertThat(json).contains("\"annotatedDateTime\":\"2024/03/31 08:09\"");
                });
    }

    @Test
    void shouldSerializeJsonEnumDerivedNameWithDefaultFields() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new EnumPayload(1)));

                    assertThat(tree.get("status").intValue()).isEqualTo(1);
                    assertThat(tree.get("statusName").textValue()).isEqualTo("Enabled");
                });
    }

    @Test
    void shouldUseLegacyKeyValueEnumFieldsAsDefaultFallback() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new LegacyEnumPayload(1)));

                    assertThat(tree.get("statusName").textValue()).isEqualTo("Enabled");
                });
    }

    @Test
    void shouldUseExplicitJsonEnumFieldsAndSuffix() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new ExplicitEnumPayload(1)));

                    assertThat(tree.get("statusLabel").textValue()).isEqualTo("Enabled");
                });
    }

    @Test
    void shouldUseExplicitJsonEnumFieldsWhenGlobalMappingsAreEmpty() throws Exception {
        VeloProperties properties = new VeloProperties();
        properties.getJackson().setEnumMappings(Collections.emptyMap());

        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new ExplicitEnumPayload(1)));

                    assertThat(tree.get("statusLabel").textValue()).isEqualTo("Enabled");
                });
    }

    @Test
    void shouldApplyJacksonNamingStrategyToDerivedEnumName() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context, PropertyNamingStrategies.SNAKE_CASE);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new EnumPayload(1)));

                    assertThat(tree.get("status_name").textValue()).isEqualTo("Enabled");
                    assertThat(tree.get("statusName")).isNull();
                });
    }

    @Test
    void shouldSkipJsonEnumDerivedNameWhenTargetFieldExists() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new ConflictingEnumPayload(1)));

                    assertThat(tree.get("statusName").textValue()).isEqualTo("Existing");
                });
    }

    @Test
    void shouldNotAccessJavaLangEnumNameWhenEnumNameFieldIsMissing() throws Exception {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(new CodeOnlyEnumPayload(1)));

                    assertThat(tree.get("status").intValue()).isEqualTo(1);
                    assertThat(tree.get("statusName")).isNull();
                });
    }

    @Test
    void shouldDeserializeXssIgnoredStringWithoutJsonDecode() {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .withBean(JsonProcessorProvider.class, () -> clazz -> {
                    try {
                        return clazz.getDeclaredConstructor().newInstance();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                })
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    StringPayload payload = mapper.readValue("{\"name\":\"ok\"}", StringPayload.class);

                    assertThat(payload.getName()).isEqualTo("ok");
                });
    }

    @Test
    void shouldApplyStringAnnotationsAndConfiguredJacksonXss() {
        VeloProperties properties = new VeloProperties();
        properties.getXss().setJacksonEnabled(true);
        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .withBean(JsonProcessorProvider.class, () -> clazz -> {
                    try {
                        return clazz.getDeclaredConstructor().newInstance();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                })
                .withBean(XssCleaner.class, () -> html -> html.replace("<b>", "").replace("</b>", ""))
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    StringTransformPayload payload = mapper
                            .readValue(
                                    "{\"encoded\":\"abc\",\"decoded\":\"ABC\","
                                            + "\"cleaned\":\"<b>safe</b>\",\"ignored\":\"<b>raw</b>\"}",
                                    StringTransformPayload.class);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(payload));

                    assertThat(payload.getDecoded()).isEqualTo("abc");
                    assertThat(payload.getCleaned()).isEqualTo("safe");
                    assertThat(payload.getIgnored()).isEqualTo("<b>raw</b>");
                    assertThat(tree.get("encoded").textValue()).isEqualTo("ABC");
                });
    }

    @Test
    void shouldKeepUnannotatedStringsUnchangedWhenJacksonXssTargetIsDisabled() {
        VeloProperties properties = new VeloProperties();
        properties.getXss().setJacksonEnabled(false);
        contextRunner
                .withBean(VeloProperties.class, () -> properties)
                .withBean(JsonProcessorProvider.class, () -> clazz -> {
                    try {
                        return clazz.getDeclaredConstructor().newInstance();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                })
                .withBean(XssCleaner.class, () -> html -> html.replace("<b>", "").replace("</b>", ""))
                .run(context -> {
                    JsonMapper mapper = jsonMapper(context);
                    StringTransformPayload payload = mapper.readValue(
                            "{\"encoded\":\"abc\",\"decoded\":\"ABC\","
                                    + "\"cleaned\":\"<b>safe</b>\",\"ignored\":\"<b>raw</b>\"}",
                            StringTransformPayload.class);
                    JsonNode tree = mapper.readTree(mapper.writeValueAsString(payload));

                    assertThat(payload.getDecoded()).isEqualTo("abc");
                    assertThat(payload.getCleaned()).isEqualTo("<b>safe</b>");
                    assertThat(payload.getIgnored()).isEqualTo("<b>raw</b>");
                    assertThat(tree.get("encoded").textValue()).isEqualTo("ABC");
                });
    }

    @Test
    void shouldRoundTripRedisJsonSerializer() {
        contextRunner
                .withBean(VeloProperties.class, VeloProperties::new)
                .run(context -> {
                    RedisSerializer<Object> serializer = context.getBean(RedisSerializer.class);
                    Object value = serializer.deserialize(serializer.serialize(new RedisPayload("ok")));

                    assertThat(value).isInstanceOf(RedisPayload.class);
                    assertThat(((RedisPayload) value).getName()).isEqualTo("ok");
                });
    }

    private static JsonMapper jsonMapper(org.springframework.context.ApplicationContext context) {
        return jsonMapper(context, null);
    }

    private static JsonMapper jsonMapper(org.springframework.context.ApplicationContext context,
                                         PropertyNamingStrategy propertyNamingStrategy) {
        JsonMapper.Builder builder = JsonMapper.builder();
        if (propertyNamingStrategy != null) {
            builder.propertyNamingStrategy(propertyNamingStrategy);
        }
        context.getBeansOfType(JsonMapperBuilderCustomizer.class)
                .values()
                .forEach(customizer -> customizer.customize(builder));
        return builder.build();
    }

    static class SamplePayload {
        private final Long id;
        private final Long unsafeId;
        private final BigDecimal amount;
        private final Double ratio;
        private final Float score;
        private final LocalDateTime createdAt;

        SamplePayload(Long id, Long unsafeId, BigDecimal amount, Double ratio, Float score, LocalDateTime createdAt) {
            this.id = id;
            this.unsafeId = unsafeId;
            this.amount = amount;
            this.ratio = ratio;
            this.score = score;
            this.createdAt = createdAt;
        }

        public Long getId() {
            return id;
        }

        public Long getUnsafeId() {
            return unsafeId;
        }

        public BigDecimal getAmount() {
            return amount;
        }

        public Double getRatio() {
            return ratio;
        }

        public Float getScore() {
            return score;
        }

        public LocalDateTime getCreatedAt() {
            return createdAt;
        }
    }

    static class DatePayload {
        private Date dateOnly;
        private Date dateTime;
        @JsonFormat(pattern = "yyyy/MM/dd", timezone = "UTC")
        private Date annotatedDate;
        @JsonFormat(pattern = "yyyy/MM/dd HH:mm")
        private LocalDateTime annotatedDateTime;

        public DatePayload() {
        }

        public Date getDateOnly() {
            return dateOnly;
        }

        public void setDateOnly(Date dateOnly) {
            this.dateOnly = dateOnly;
        }

        public Date getDateTime() {
            return dateTime;
        }

        public void setDateTime(Date dateTime) {
            this.dateTime = dateTime;
        }

        public Date getAnnotatedDate() {
            return annotatedDate;
        }

        public void setAnnotatedDate(Date annotatedDate) {
            this.annotatedDate = annotatedDate;
        }

        public LocalDateTime getAnnotatedDateTime() {
            return annotatedDateTime;
        }

        public void setAnnotatedDateTime(LocalDateTime annotatedDateTime) {
            this.annotatedDateTime = annotatedDateTime;
        }
    }

    static class ScientificAmountPayload {
        private final BigDecimal amount;

        ScientificAmountPayload(BigDecimal amount) {
            this.amount = amount;
        }

        public BigDecimal getAmount() {
            return amount;
        }
    }

    static class BigIntegerPayload {
        private final java.math.BigInteger value;

        BigIntegerPayload(java.math.BigInteger value) {
            this.value = value;
        }

        public java.math.BigInteger getValue() {
            return value;
        }
    }

    static class EnumPayload {
        @JsonEnum(StatusEnum.class)
        private final Integer status;

        EnumPayload(Integer status) {
            this.status = status;
        }

        public Integer getStatus() {
            return status;
        }
    }

    static class LegacyEnumPayload {
        @JsonEnum(LegacyStatusEnum.class)
        private final Integer status;

        LegacyEnumPayload(Integer status) {
            this.status = status;
        }

        public Integer getStatus() {
            return status;
        }
    }

    static class ExplicitEnumPayload {
        @JsonEnum(value = ExplicitStatusEnum.class, codeField = "id", nameField = "label", nameSuffix = "label")
        private final Integer status;

        ExplicitEnumPayload(Integer status) {
            this.status = status;
        }

        public Integer getStatus() {
            return status;
        }
    }

    static class ConflictingEnumPayload extends EnumPayload {
        ConflictingEnumPayload(Integer status) {
            super(status);
        }

        public String getStatusName() {
            return "Existing";
        }
    }

    static class CodeOnlyEnumPayload {
        @JsonEnum(CodeOnlyStatusEnum.class)
        private final Integer status;

        CodeOnlyEnumPayload(Integer status) {
            this.status = status;
        }

        public Integer getStatus() {
            return status;
        }
    }

    static class StringPayload {
        @XssIgnore
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    static class StringTransformPayload {
        @JsonEncode(UppercaseProcessor.class)
        private String encoded;
        @JsonDecode(LowercaseProcessor.class)
        private String decoded;
        private String cleaned;
        @XssIgnore
        private String ignored;

        public String getEncoded() {
            return encoded;
        }

        public void setEncoded(String encoded) {
            this.encoded = encoded;
        }

        public String getDecoded() {
            return decoded;
        }

        public void setDecoded(String decoded) {
            this.decoded = decoded;
        }

        public String getCleaned() {
            return cleaned;
        }

        public void setCleaned(String cleaned) {
            this.cleaned = cleaned;
        }

        public String getIgnored() {
            return ignored;
        }

        public void setIgnored(String ignored) {
            this.ignored = ignored;
        }
    }

    public static class UppercaseProcessor implements java.util.function.Function<String, String> {
        @Override
        public String apply(String value) {
            return value == null ? null : value.toUpperCase();
        }
    }

    public static class LowercaseProcessor implements java.util.function.Function<String, String> {
        @Override
        public String apply(String value) {
            return value == null ? null : value.toLowerCase();
        }
    }

    static class RedisPayload {
        private String name;

        RedisPayload() {
        }

        RedisPayload(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    enum StatusEnum {
        ENABLED(1, "Enabled");

        private final int code;
        private final String name;

        StatusEnum(int code, String name) {
            this.code = code;
            this.name = name;
        }
    }

    enum LegacyStatusEnum {
        ENABLED(1, "Enabled");

        private final int key;
        private final String value;

        LegacyStatusEnum(int key, String value) {
            this.key = key;
            this.value = value;
        }
    }

    enum ExplicitStatusEnum {
        ENABLED(1, "Enabled");

        private final int id;
        private final String label;

        ExplicitStatusEnum(int id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    enum CodeOnlyStatusEnum {
        ENABLED(1);

        private final int code;

        CodeOnlyStatusEnum(int code) {
            this.code = code;
        }
    }
}
