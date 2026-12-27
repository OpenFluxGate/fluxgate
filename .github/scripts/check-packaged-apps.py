#!/usr/bin/env python3
"""Start the shipped standalone samples and Envoy JAR against disposable CI services."""
import argparse
from contextlib import contextmanager
import os
from pathlib import Path
import re
import subprocess
import time
import uuid
from urllib.error import HTTPError
from urllib.parse import urlsplit, urlunsplit
from urllib.request import Request, urlopen
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]


def request(base, path, method="GET"):
    try:
        with urlopen(Request(base + path, method=method), timeout=5) as response:
            return response.status
    except HTTPError as error:
        return error.code


@contextmanager
def disposable_redis():
    # The examples use fixed rule IDs. A fresh Redis isolates every run, including concurrent CI.
    cid = subprocess.check_output(["docker", "run", "-d", "--rm", "-p", "127.0.0.1::6379",
                                   "redis:7.2.5-alpine"], text=True).strip()
    try:
        for attempt in range(40):
            ping = subprocess.run(["docker", "exec", cid, "redis-cli", "ping"], capture_output=True)
            if ping.stdout.strip() == b"PONG":
                break
            time.sleep(0.25)
        else:
            raise RuntimeError("The disposable sample Redis did not become ready")
        host = subprocess.check_output(["docker", "port", cid, "6379/tcp"], text=True).strip()
        yield "redis://" + host
    finally:
        subprocess.run(["docker", "stop", cid], check=True, stdout=subprocess.DEVNULL)


def verify(name, java, version, out, number, repository, redis_uri):
    envoy = name == "fluxgate-envoy-extauth"
    folder = ROOT / name if envoy else ROOT / "fluxgate-samples" / name
    jar = folder / "target" / f"{name}-{version}.jar"
    redis = urlsplit(redis_uri)
    mongo = urlsplit(os.environ["FLUXGATE_MONGO_URI"])
    db = f"fg_smoke_{number}_{uuid.uuid4().hex[:12]}"
    redis = urlunsplit(redis._replace(path=f"/{number}"))
    mongo = urlunsplit(mongo._replace(path="/" + db))
    launch = ["-jar", str(jar)]
    if name.endswith("java21"):
        # This sample ships a thin JAR. Use its actual runtime dependencies and main class.
        cp = out / "java21-classpath.txt"
        with (out / "java21-classpath.log").open("w") as output:
            subprocess.run([str(ROOT / "mvnw"), "-B", "-ntp", "-f", str(folder / "pom.xml"),
                            "-Dmaven.repo.local=" + str(repository),
                            "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath",
                            "-DincludeScope=runtime", "-Dmdep.outputFile=" + str(cp.resolve())],
                           stdout=output, stderr=subprocess.STDOUT, check=True)
        launch = ["-cp", str(jar) + os.pathsep + cp.read_text().strip(),
                  "org.fluxgate.sample.standalone.StandaloneJava21Application"]
    args = [str(Path(java) / "bin/java"), *launch, "--server.address=127.0.0.1",
            "--server.port=0", "--fluxgate.redis.uri=" + redis, "--fluxgate.mongo.uri=" + mongo,
            "--fluxgate.mongo.database=" + db, "--spring.redis.url=" + redis, "--spring.data.redis.url=" + redis,
            "--spring.data.mongodb.uri=" + mongo, "--spring.mongodb.uri=" + mongo]
    if envoy:
        args.append("--spring.profiles.active=pilot")
    log = out / (name + ".log")
    with log.open("w") as output:
        process = subprocess.Popen(args, cwd=out, stdout=output, stderr=subprocess.STDOUT)
        try:
            until = time.monotonic() + 90
            while process.poll() is None and time.monotonic() < until:
                data = log.read_text(errors="replace")
                port = re.search(r"Tomcat started on port(?:\(s\))?[: ]+(\d+)", data)
                if port and re.search(r"Started \w+ in [\d.]+ seconds", data):
                    break
                time.sleep(0.2)
            else:
                raise RuntimeError(f"{name} failed to start: {log}")
            base = "http://127.0.0.1:" + port.group(1)
            if envoy:
                statuses = [request(base, path) for path in ["/healthz", "/readyz"] + ["/authz/api/items"] * 3]
                wanted = [200, 200, 200, 200, 429]
            else:
                statuses = [request(base, "/actuator/health"), request(base, "/api/admin/rules/multi-filter", "POST")]
                statuses += [request(base, "/api/test/multi-filter") for _ in range(11)]
                wanted = [200] * 12 + [429]
                # The filter and the aspect both charge this endpoint, 10 per minute allow 5 calls.
                statuses += [request(base, "/api/admin/rules/standalone", "POST")]
                statuses += [request(base, "/api/test/aop/aop-test1") for _ in range(6)]
                wanted += [200] * 6 + [429]
            if statuses != wanted:
                raise ValueError(f"{name}: expected {wanted}, got {statuses}. See {log}")
            print(f"PASS {name} on {java}: {statuses}", flush=True)
        finally:
            process.terminate()
            try:
                process.wait(timeout=8)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("repository", type=Path)
    args = parser.parse_args()
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=True)
    version = ET.parse(ROOT / "pom.xml").findtext("{*}version")
    with disposable_redis() as redis_uri:
        for name, jdk, number in [("fluxgate-sample-standalone-java11", "JAVA11_HOME", 11),
                                  ("fluxgate-sample-standalone-java21", "JAVA21_HOME", 12),
                                  ("fluxgate-envoy-extauth", "JAVA21_HOME", 13)]:
            verify(name, os.environ[jdk], version, out, number, args.repository.resolve(), redis_uri)
