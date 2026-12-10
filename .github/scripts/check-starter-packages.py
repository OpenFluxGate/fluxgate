#!/usr/bin/env python3
"""Verify published class targets, processor output, registration and starter annotations in built JARs."""
import argparse
import json
from pathlib import Path
import zipfile
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
IMPORTS = "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"
META = "META-INF/spring-configuration-metadata.json"
BASELINES = {"fluxgate-core": 55, "fluxgate-redis-ratelimiter": 55, "fluxgate-mongo-adapter": 55,
             "fluxgate-control-support": 55, "fluxgate-envoy-extauth": 61, "fluxgate-testkit": 55,
             **{f"fluxgate-spring-boot{n}-starter": 55 if n == 2 else 61 for n in (2, 3, 4)}}


def check(root):
    version = ET.parse(root / "pom.xml").findtext("{*}version")
    starters = []
    for module, target in BASELINES.items():
        jar = root / module / "target" / f"{module}-{version}.jar"
        with zipfile.ZipFile(jar) as archive:
            names = archive.namelist()
            own = [n for n in names if n.endswith(".class")
                   and n.removeprefix("BOOT-INF/classes/").startswith("org/fluxgate/")]
            majors = {int.from_bytes(archive.read(n)[6:8], "big") for n in own}
            if majors != {target}:
                raise ValueError(f"{jar}: expected major {target}, found {majors}")
            if module.endswith("starter") or module == "fluxgate-control-support":
                keys = {p["name"] for p in json.loads(archive.read(META))["properties"]}
                contract = (Path(__file__).resolve().parents[1] / "tests/starter-metadata" /
                            ("starter.txt" if module.endswith("starter") else "control.txt"))
                if keys != set(contract.read_text().splitlines()):
                    raise ValueError(f"{module}: configuration keys differ from {contract.name}")
            if module.endswith("starter"):
                imports = [s.strip() for s in archive.read(IMPORTS).decode().splitlines()
                           if s.strip() and not s.startswith("#")]
                if len(set(imports)) != 9 or len(imports) != 9:
                    raise ValueError(f"{module}: expected nine distinct auto-configurations")
                for name in imports:
                    if name.replace(".", "/") + ".class" not in names:
                        raise ValueError(f"{module}: missing auto-configuration {name}")
                key = "org.springframework.boot." + ("" if "boot4" in module else "env.") + "EnvironmentPostProcessor"
                factories = archive.read("META-INF/spring.factories").decode().replace("\\\n", "")
                if key + "=org.fluxgate.spring.actuator.FluxgateHealthStatusEnvironmentPostProcessor" not in factories.replace(" ", ""):
                    raise ValueError(f"{module}: missing health post-processor registration")
                annotations = {n for n in own if n.startswith("org/fluxgate/spring/annotation/")}
                starters.append((set(imports), annotations))
            print(f"{module}: {len(own)} classes at major {target}")
    if not all(contract == starters[0] for contract in starters):
        raise ValueError("The starter registrations or public annotation types differ")
    print(f"PASS package contracts ({len(BASELINES)} JARs, 3 starters, control metadata)")


def release_layout(root, effective_file):
    projects = ET.parse(effective_file).getroot().findall("{*}project")
    expected = {"fluxgate", *BASELINES}
    ids = {project.findtext("{*}artifactId") for project in projects}
    if not expected <= ids:
        raise ValueError("Incomplete effective release reactor")
    for project in projects:
        name = project.findtext("{*}artifactId")
        publish = name in expected
        if (project.findtext("{*}properties/{*}maven.deploy.skip", "false") == "true") == publish:
            raise ValueError(f"{name}: unexpected deploy scope")
        plugins = {plugin.findtext("{*}artifactId"): plugin for plugin in
                   project.findall("{*}build/{*}plugins/{*}plugin")}
        central = plugins["central-publishing-maven-plugin"]
        excluded = {a.text for a in central.findall("{*}configuration/{*}excludeArtifacts/{*}artifact")}
        if excluded != ids - expected:
            raise ValueError(f"{name}: publisher exclusions differ from the deploy scope")
        if publish and "sign" not in [g.text for g in plugins["maven-gpg-plugin"].findall(
                "{*}executions/{*}execution/{*}goals/{*}goal")]:
            raise ValueError(f"{name}: missing signing goal in the release profile")
        if name not in BASELINES:
            continue
        version = project.findtext("{*}version")
        for classifier, member in (("sources", ".java"), ("javadoc", "index.html")):
            path = root / name / "target" / f"{name}-{version}-{classifier}.jar"
            with zipfile.ZipFile(path) as archive:
                if not any(entry.endswith(member) for entry in archive.namelist()):
                    raise ValueError(f"Empty {classifier} archive: {path}")
    bom = json.loads((root / "target/bom.json").read_text())
    version = ET.parse(root / "pom.xml").findtext("{*}version")
    own = {(c["name"], c["version"]) for c in bom["components"] if c.get("group") == "io.github.openfluxgate"}
    if own != {(name, version) for name in BASELINES} or bom["bomFormat"] != "CycloneDX":
        raise ValueError(f"Unexpected release modules in the aggregate SBOM: {own}")
    n = len(BASELINES)
    print(f"PASS unsigned release layout: {n + 1} POMs, {n} binaries, {n} source and {n} Javadoc JARs,"
          " SBOM and signing configuration")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--release-effective-pom", type=Path)
    args = parser.parse_args()
    check(args.root)
    if args.release_effective_pom:
        release_layout(args.root, args.release_effective_pom)
