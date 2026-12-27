#!/usr/bin/env python3
"""Package an independent Boot application, check its actual libraries and exercise it on each JVM."""
import argparse
import hashlib
import io
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import uuid
import zipfile
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
PATCHES = ("2.7.18", "3.5.16", "4.0.10", "4.1.3", "4.2.0")
# Boot 2.7 manages a driver the MongoDB adapter cannot use. The README of the starter names this one.
BOOT2_MONGODB_DRIVER = "5.2.1"
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def execute(command, log, expected=None):
    with log.open("w") as output:
        result = subprocess.run(command, stdout=output, stderr=subprocess.STDOUT, timeout=600)
    lines = log.read_text(errors="replace").splitlines()
    # What the JVM and reflection throw only for a missing or changed class. Static initialisers and
    # native libraries also fail for other reasons, so their errors are not here.
    linkage = (
        "UnsupportedClassVersionError", "NoSuchMethodError", "NoClassDefFoundError", "AbstractMethodError",
        "NoSuchFieldError", "IncompatibleClassChangeError", "IllegalAccessError", "InstantiationError",
        "ClassFormatError", "ClassCircularityError", "VerifyError", "BootstrapMethodError",
        "GenericSignatureFormatError", "MalformedParameterizedTypeException", "TypeNotPresentException",
        "EnumConstantNotPresentException", "AnnotationTypeMismatchException", "IncompleteAnnotationException",
        "AnnotationFormatError")
    if expected and any(error in line for error in linkage for line in lines):
        raise RuntimeError(f"Linkage error while probing {log}")
    if result.returncode or (expected and not any(line.startswith(expected) for line in lines)):
        raise RuntimeError(f"{log}\n" + "\n".join(lines[-48:]))
    if expected:
        print(next(line for line in lines if line.startswith(expected)), flush=True)


def verify_libraries(jar, repository, version, boot, adapters, aligned):
    major = int(boot[0])
    with zipfile.ZipFile(jar) as archive:
        libs = {Path(name).name: name for name in archive.namelist()
                if name.startswith("BOOT-INF/lib/") and name.endswith(".jar")}
        starters = [name for name in libs if name.startswith("fluxgate-spring-boot")]
        expected_starter = f"fluxgate-spring-boot{major}-starter-{version}.jar"
        if starters != [expected_starter]:
            raise ValueError(f"Unexpected packaged starters: {starters}")
        for name, member in libs.items():
            if name.startswith("fluxgate-"):
                module = name.removesuffix(f"-{version}.jar")
                installed = repository / "io/github/openfluxgate" / module / version / name
                if archive.read(member) != installed.read_bytes():
                    raise ValueError(f"Packaged candidate differs from {installed}")
        expected = {
            "spring-core-": "5.3.39" if aligned else {
                "2.7.18": "5.3.31", "3.5.16": "6.2.19", "4.0.10": "7.0.11",
                "4.1.3": "7.0.11", "4.2.0": "7.1.0",
            }[boot],
            "spring-boot-": boot,
        }
        for prefix, release in expected.items():
            if prefix + release + ".jar" not in libs:
                raise ValueError(f"Missing {prefix}{release} in {jar}")
        for adapter in ("fluxgate-mongo-adapter-", "fluxgate-redis-ratelimiter-"):
            if any(name.startswith(adapter) for name in libs) != adapters:
                raise ValueError(f"Unexpected optional dependency: {adapter}")
        def releases(pattern):
            matches = [re.fullmatch(pattern + r"-(\d[\w.-]*)\.jar", name) for name in libs]
            return {match.group(1) for match in matches if match}
        spring = releases(r"spring-(?:core|beans|context|expression|web|webmvc|aop|jcl|tx)")
        if spring != {expected["spring-core-"]}:
            raise ValueError(f"Mixed Spring Framework in the executable: {spring}")
        families = {
            "micrometer": releases(r"micrometer-(?:core|commons|observation|jakarta9)"),
            "jackson-databind": releases("jackson-databind"),
            "slf4j": releases("slf4j-api"),
            "lettuce": releases("lettuce-core"),
            "mongodb": releases(r"(?:mongodb-driver-(?:core|sync)|bson)"),
            "netty": releases(r"netty-[a-z-]+"),
        }
        for family, versions in families.items():
            required = family not in {"lettuce", "mongodb", "netty"} or adapters
            if len(versions) != int(required):
                raise ValueError(f"Unexpected {family} versions in executable: {versions}")
        bom = repository / "org/springframework/boot/spring-boot-dependencies" / boot / f"spring-boot-dependencies-{boot}.pom"
        props = ET.parse(bom).find("m:properties", NS)
        for family, versions in families.items():
            if not versions:
                continue
            key = "jackson-bom" if family == "jackson-databind" else family
            managed = props.findtext("m:" + key + ".version", namespaces=NS)
            if family == "mongodb" and major == 2:
                managed = BOOT2_MONGODB_DRIVER
            if versions != {managed}:
                raise ValueError(f"{family}: packaged {versions}, expected {managed} on Boot {boot}")
        resolved = {name: sorted(versions) for name, versions in families.items()}
        resolved.update({"spring": sorted(spring), "boot": [boot]})
        (jar.parent / "runtime-versions.json").write_text(json.dumps(resolved, indent=2) + "\n")
        # The embedded servlet container carries Servlet, even when there is no API jar.
        tomcat = [name for name in libs if name.startswith("tomcat-embed-core-")]
        if len(tomcat) != 1:
            raise ValueError(f"Unexpected containers: {tomcat}")
        servlet = ("javax" if major == 2 else "jakarta") + "/servlet/Filter.class"
        with zipfile.ZipFile(io.BytesIO(archive.read(libs[tomcat[0]]))) as container:
            if servlet not in container.namelist():
                raise ValueError(f"Missing {servlet}")
        (jar.parent / "packaged-libs.txt").write_text("\n".join(sorted(libs)) + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--boot", required=True, choices=PATCHES)
    parser.add_argument("--repository", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--java-home", required=True, action="append", type=Path)
    parser.add_argument("--adapters", action="store_true")
    parser.add_argument("--aligned-boot2", action="store_true")
    args = parser.parse_args()
    boot = args.boot
    major = int(boot[0])
    if args.aligned_boot2 and major != 2:
        parser.error("The Spring 5.3.39 alignment uses Boot 2.")
    version = ET.parse(ROOT / "pom.xml").findtext("m:version", namespaces=NS)
    work = args.output.resolve()
    shutil.copytree(ROOT / ".github/tests/starter-consumer", work, dirs_exist_ok=True,
                    ignore=shutil.ignore_patterns("target"))
    pom = work / "pom.xml"
    marker = "    <dependencyManagement>\n        <dependencies>"
    if args.adapters and major == 2:
        drivers = "".join(f"""
            <dependency>
                <groupId>org.mongodb</groupId>
                <artifactId>{artifact}</artifactId>
                <version>{BOOT2_MONGODB_DRIVER}</version>
            </dependency>""" for artifact in (
                "mongodb-driver-sync", "mongodb-driver-core", "bson", "bson-record-codec"))
        pom.write_text(pom.read_text().replace(marker, marker + drivers, 1))
    if args.aligned_boot2:
        # Same import precedence as the Java 11 sample in this repository.
        framework = """
            <dependency>
                <groupId>org.springframework</groupId>
                <artifactId>spring-framework-bom</artifactId>
                <version>5.3.39</version>
                <type>pom</type><scope>import</scope>
            </dependency>"""
        pom.write_text(pom.read_text().replace(marker, marker + framework, 1))
    repository = args.repository.resolve()
    mvn = [str(ROOT / "mvnw"), "-B", "-ntp", "-f", str(pom),
           f"-Dmaven.repo.local={repository}", f"-Dfluxgate.version={version}",
           f"-Dstarter=fluxgate-spring-boot{major}-starter", f"-Dboot.version={boot}"]
    if major < 4:
        mvn += ["-Dweb.starter=spring-boot-starter-web", "-Daspect.starter=spring-boot-starter-aop"]
    if major == 2:
        mvn += ["-Dmaven.compiler.release=11"]
    if args.adapters:
        mvn += ["-Padapters"]
    tree = "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:tree"
    execute(mvn + ["clean", "package", tree, "-Dscope=runtime", "-Dverbose",
                   "-DoutputFile=target/runtime-tree.txt"], work / "package.log")
    jar = work / "target/starter-consumer-1.jar"
    verify_libraries(jar, repository, version, boot, args.adapters, args.aligned_boot2)
    runs = []
    for index, home in enumerate(args.java_home):
        java = str(home / "bin/java")
        def probe(mode, options=(), properties=()):
            log = work / f"jvm-{index}-{mode}.log"
            execute([java, f"-Dprobe.mode={mode}", *options, "-jar", str(jar), *properties],
                    log, f"PASS boot={boot} ")
            runs.append(next(line for line in log.read_text().splitlines() if line.startswith("PASS ")))
        probe("aspect" if args.adapters else "memory")
        if not args.adapters and index == 0:
            probe("context", properties=["--server.servlet.context-path=/shop"])
        if major == 4 and index == 0:
            probe("off", properties=["--fluxgate.actuator.health.enabled=false", "--fluxgate.metrics.enabled=false"])
            probe("custom", ["-Dprobe.degraded=418"], ["--management.endpoint.health.status.http-mapping.degraded=418"])
        if args.adapters and index == 0:
            unreachable = [
                "--fluxgate.ratelimit.mode=REDIS", "--fluxgate.redis.enabled=true",
                "--fluxgate.redis.uri=redis://127.0.0.1:1", "--fluxgate.redis.timeout-ms=200",
                "--fluxgate.ratelimit.fallback.mode=NONE"]
            probe("redis-down", properties=unreachable)
            probe("cluster-down", properties=unreachable + ["--fluxgate.redis.mode=CLUSTER"])
            # The caller supplies private, disposable test services, just as the Maven ITs do.
            tag = uuid.uuid4().hex[:12]
            probe("fallback", properties=[
                "--fluxgate.ratelimit.mode=REDIS", "--fluxgate.redis.enabled=true",
                "--fluxgate.redis.uri=redis://127.0.0.1:1", "--fluxgate.redis.timeout-ms=200",
                "--fluxgate.ratelimit.fallback.mode=IN_MEMORY"])
            backend = ["--fluxgate.ratelimit.mode=REDIS", "--fluxgate.redis.enabled=true",
                       "--fluxgate.redis.fail-fast=true", "--fluxgate.mongo.enabled=true",
                       "--fluxgate.mongo.ddl-auto=create", "--fluxgate.mongo.uri=" + os.environ["FLUXGATE_MONGO_URI"],
                       "--fluxgate.mongo.database=fg_consumer_" + tag]
            standalone = backend + ["--fluxgate.redis.uri=" + os.environ["FLUXGATE_REDIS_URI"]]
            options = ["-Dprobe.filter-id=filter-" + tag]
            probe("backends", options, standalone)
            probe("shared", options, standalone)  # A new JVM observes the first application's empty bucket.
            cluster = os.environ.get("FLUXGATE_REDIS_CLUSTER_URI", "redis://127.0.0.1:7100")
            probe("cluster", options, backend + ["--fluxgate.redis.mode=CLUSTER", "--fluxgate.redis.uri=" + cluster])
    (work / "result.json").write_text(json.dumps({
        "boot": boot, "version": version, "adapters": args.adapters, "aligned_boot2": args.aligned_boot2,
        "jar_sha256": hashlib.sha256(jar.read_bytes()).hexdigest(), "runs": runs}, indent=2) + "\n")


if __name__ == "__main__":
    main()
