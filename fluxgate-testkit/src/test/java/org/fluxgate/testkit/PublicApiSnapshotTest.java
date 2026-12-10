package org.fluxgate.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.fluxgate.testkit.support.InMemoryRateLimitHandler;
import org.junit.jupiter.api.Test;

/**
 * Fails when a public signature of the testkit changes, so that a change to the published API is
 * always deliberate. The expected list is the test resource that SNAPSHOT names. After an intended
 * change, follow the deprecation rules in GOVERNANCE.md and regenerate the list by running the test
 * with fluxgate.testkit.api.update set to true.
 */
class PublicApiSnapshotTest {

  private static final String UPDATE_PROPERTY = "fluxgate.testkit.api.update";
  private static final Path SNAPSHOT =
      Paths.get("src", "test", "resources", "org", "fluxgate", "testkit", "public-api.txt");

  @Test
  void publicApiMatchesTheSnapshot() throws Exception {
    List<String> actual = describePublicApi();

    if (Boolean.getBoolean(UPDATE_PROPERTY)) {
      Files.createDirectories(SNAPSHOT.getParent());
      Files.write(SNAPSHOT, actual, StandardCharsets.UTF_8);
    }

    assertThat(Files.exists(SNAPSHOT))
        .as("snapshot %s, create it with -D%s=true", SNAPSHOT, UPDATE_PROPERTY)
        .isTrue();
    List<String> expected = Files.readAllLines(SNAPSHOT, StandardCharsets.UTF_8);
    assertThat(actual)
        .as(
            "public testkit API. If the change is intended, follow the GOVERNANCE.md deprecation"
                + " rules and rerun with -D%s=true",
            UPDATE_PROPERTY)
        .containsExactlyElementsOf(expected);
  }

  private static List<String> describePublicApi()
      throws IOException, URISyntaxException, ClassNotFoundException {
    Path classes =
        Paths.get(
            InMemoryRateLimitHandler.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
    List<String> names;
    try (Stream<Path> files =
        Files.walk(classes.resolve(Paths.get("org", "fluxgate", "testkit")))) {
      names =
          files
              .map(path -> classes.relativize(path).toString())
              .filter(name -> name.endsWith(".class"))
              .map(
                  name -> name.substring(0, name.length() - 6).replace('\\', '/').replace('/', '.'))
              .sorted()
              .collect(Collectors.toList());
    }

    List<String> lines = new ArrayList<>();
    for (String name : names) {
      Class<?> type = Class.forName(name, false, PublicApiSnapshotTest.class.getClassLoader());
      if (!isVisible(type)) {
        continue;
      }
      lines.add(header(type));
      List<String> members = new ArrayList<>();
      for (Constructor<?> constructor : type.getDeclaredConstructors()) {
        if (isVisible(constructor.getModifiers()) && !constructor.isSynthetic()) {
          members.add("  " + constructor.toGenericString());
        }
      }
      for (Method method : type.getDeclaredMethods()) {
        if (isVisible(method.getModifiers()) && !method.isSynthetic() && !method.isBridge()) {
          members.add("  " + method.toGenericString());
        }
      }
      for (Field field : type.getDeclaredFields()) {
        if (isVisible(field.getModifiers()) && !field.isSynthetic()) {
          members.add("  " + field.toGenericString());
        }
      }
      members.sort(null);
      lines.addAll(members);
    }
    return lines;
  }

  private static boolean isVisible(Class<?> type) {
    for (Class<?> current = type; current != null; current = current.getEnclosingClass()) {
      if (current.isAnonymousClass()
          || current.isLocalClass()
          || !isVisible(current.getModifiers())) {
        return false;
      }
    }
    return true;
  }

  private static boolean isVisible(int modifiers) {
    return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers);
  }

  private static String header(Class<?> type) {
    StringBuilder header = new StringBuilder(type.toGenericString());
    if (type.getGenericSuperclass() != null && type.getSuperclass() != Object.class) {
      header.append(" extends ").append(type.getGenericSuperclass().getTypeName());
    }
    if (type.getGenericInterfaces().length > 0) {
      header
          .append(type.isInterface() ? " extends " : " implements ")
          .append(
              Arrays.stream(type.getGenericInterfaces())
                  .map(java.lang.reflect.Type::getTypeName)
                  .collect(Collectors.joining(", ")));
    }
    return header.toString();
  }
}
