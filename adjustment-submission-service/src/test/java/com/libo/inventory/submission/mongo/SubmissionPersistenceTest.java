package com.libo.inventory.submission.mongo;

import com.libo.inventory.submission.AdjustmentSubmissionApplication;
import com.libo.inventory.submission.mongo.document.AdjustmentDetails;
import com.libo.inventory.submission.mongo.document.AdjustmentTemplate;
import com.libo.inventory.submission.mongo.document.TemplateFieldType;
import com.libo.inventory.submission.mongo.repository.AdjustmentDetailsRepository;
import com.libo.inventory.submission.mongo.repository.AdjustmentTemplateRepository;
import com.libo.inventory.submission.repository.AdjustmentSubmissionRepository;
import com.libo.inventory.submission.repository.NotificationRepository;
import com.libo.inventory.submission.repository.SubmissionImageRepository;
import com.mongodb.client.MongoClient;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MongoConverter;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SubmissionPersistenceTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(AdjustmentSubmissionApplication.class)
            .withPropertyValues("spring.datasource.url=jdbc:h2:mem:stage2;MODE=MySQL",
                    "spring.datasource.username=sa", "spring.datasource.password=",
                    "spring.jpa.hibernate.ddl-auto=none", "storage.image.enabled=false",
                    "submission.oauth2.client-secret=test-only");

    @Test
    void defaultProfileKeepsJpaWithoutMongo() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(AdjustmentSubmissionRepository.class).hasSingleBean(NotificationRepository.class)
                .doesNotHaveBean(SubmissionImageRepository.class)
                .doesNotHaveBean(MongoClient.class).doesNotHaveBean(MongoTemplate.class)
                .doesNotHaveBean(AdjustmentTemplateRepository.class)
                .doesNotHaveBean(AdjustmentDetailsRepository.class));
    }

    @Test
    void mongoProfileKeepsJpaAndMapsBothCollections() {
        runner.withPropertyValues("spring.profiles.active=mongo",
                        "SUBMISSION_MONGODB_URI=mongodb://localhost:27017/submission")
                .withBean(MongoClient.class, () -> mock(MongoClient.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AdjustmentSubmissionRepository.class)
                            .hasSingleBean(NotificationRepository.class)
                            .hasSingleBean(AdjustmentTemplateRepository.class)
                            .hasSingleBean(AdjustmentDetailsRepository.class);
                    var mongo = context.getBean(MongoTemplate.class);
                    assertThat(mongo.getCollectionName(AdjustmentTemplate.class)).isEqualTo("adjustment_templates");
                    assertThat(mongo.getCollectionName(AdjustmentDetails.class)).isEqualTo("adjustment_details");
                    verifyTemplate(mongo.getConverter());
                    var details = new AdjustmentDetails(UUID.randomUUID().toString(), "THEFT", 1, 2,
                            Map.of("witnesses", List.of("A", "B"), "investigationStatus", "OPEN"));
                    var bson = new Document();
                    mongo.getConverter().write(details, bson);
                    assertThat(bson.getString("_id")).isEqualTo(details.requestId());
                    assertThat(mongo.getConverter().read(AdjustmentDetails.class, bson)).isEqualTo(details);
                });
    }

    private void verifyTemplate(MongoConverter converter) {
        var bson = Document.parse("""
                {"_id":"DAMAGE_V1","requestType":"DAMAGE","displayName":"Damage","version":1,
                 "active":false,"fields":[{"name":"severity","label":"Severity","type":"ENUM",
                 "required":true,"options":["LOW","MEDIUM","HIGH"]}]}
                """);
        var template = converter.read(AdjustmentTemplate.class, bson);
        assertThat(template.id()).isEqualTo("DAMAGE_V1");
        assertThat(template.active()).isFalse();
        assertThat(template.fields().getFirst().type()).isEqualTo(TemplateFieldType.ENUM);
        assertThat(template.fields().getFirst().itemType()).isNull();
        assertThat(template.fields().getFirst().options()).containsExactly("LOW", "MEDIUM", "HIGH");
        for (var type : TemplateFieldType.values()) {
            var field = new Document("name", "example").append("label", "Example")
                    .append("type", type.name()).append("required", false);
            if (type == TemplateFieldType.ARRAY) {
                field.append("itemType", "STRING");
            }
            var mapped = converter.read(AdjustmentTemplate.FieldDefinition.class, field);
            assertThat(mapped.type()).isEqualTo(type);
            if (type == TemplateFieldType.ARRAY) {
                assertThat(mapped.itemType()).isEqualTo(TemplateFieldType.STRING);
            }
        }
    }
}
