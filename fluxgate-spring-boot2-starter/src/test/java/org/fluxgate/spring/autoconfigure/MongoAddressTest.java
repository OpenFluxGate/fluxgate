package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.fluxgate.spring.properties.FluxgateProperties;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** No log line and no exception shows a part of a MongoDB password. */
@ExtendWith(OutputCaptureExtension.class)
class MongoAddressTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "mongodb://user:7/Xk9secret@db.example.test:27017/fluxgate?authSource=admin",
        "mongodb://user:7/Xk9secret@localhost:27017",
        "mongodb://user:Xk9/secret@db.example.test:27017/fluxgate",
        "mongodb://team/user:Xk9secret@db.example.test:27017/fluxgate",
        "mongodb://user:Xk9@secret/Xk9@db.example.test:27017/fluxgate",
        "mongodb://user:7?Xk9secret@db.example.test:27017/fluxgate",
        "mongodb://user:7?Xk9secret@db.example.test:27017/fluxgate?authSource=admin",
        "mongodb://user:Xk9%secret@db.example.test:27017/fluxgate",
        "mongodb+srv://team/user:Xk9secret@cluster.example.test/fluxgate"
      })
  void refusesAPasswordThatIsNotEncoded(String uri, CapturedOutput output) {
    assertThatThrownBy(() -> create(uri))
        .isInstanceOf(IllegalArgumentException.class)
        .hasNoCause()
        .hasMessageContaining("must be percent-encoded")
        .hasMessageNotContaining("Xk9")
        .hasMessageNotContaining("secret");
    assertThat(output).doesNotContain("Xk9", "secret", "user:7");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "mongodb://localhost",
        "mongodb://localhost:27017/?appName=a@b",
        "mongodb://localhost:27017/?w=1&appName=a@b/c?d",
        "mongodb://user:Xk9%2F%3F%25%3A%40secret@localhost:27017/fluxgate?authSource=admin",
        "mongodb://user:Xk9#secret@localhost:27017/fluxgate?appName=a@b",
        "mongodb://user:Xk9secret@localhost:27017,localhost:27018/fluxgate?replicaSet=rs0"
      })
  void acceptsAnAddressThatIsRight(String uri, CapturedOutput output) {
    create(uri).close();

    assertThat(output)
        .contains("Creating FluxGate MongoClient with URI: localhost")
        .doesNotContain("Xk9", "secret");
  }

  private static FluxgateMongoClientHolder create(String uri) {
    FluxgateProperties properties = new FluxgateProperties();
    properties.getMongo().setUri(uri);
    return new FluxgateMongoAutoConfiguration(properties)
        .fluxgateMongoClientHolder(new StaticListableBeanFactory());
  }
}
