#!/usr/bin/env python3
"""Check Boot 4's runtime boundaries and query GitHub's reviewed Maven advisories by exact version."""
import argparse
import json
from pathlib import Path
import subprocess

MODULE = "fluxgate-spring-boot4-starter"


def check(tree, verbose):
    if (tree["groupId"], tree["artifactId"]) != ("io.github.openfluxgate", MODULE):
        raise ValueError("Expected the Boot 4 starter runtime dependency tree")
    if not verbose.startswith("io.github.openfluxgate:" + MODULE + ":jar:") or "org.springframework:spring-webmvc:" in verbose:
        raise ValueError("Wrong verbose runtime tree or MVC present outside test scope")
    packages = set()
    pending = list(tree["children"])
    while pending:
        node = pending.pop()
        group, name, version = (node[k] for k in ("groupId", "artifactId", "version"))
        if node["scope"] not in {"compile", "runtime"}:
            raise ValueError(f"Unexpected runtime scope: {node}")
        if group == "org.springframework" and not version.startswith("7."):
            raise ValueError(f"{name} has unexpected Spring version {version}")
        if group == "org.springframework.boot" and not version.startswith("4."):
            raise ValueError(f"{name} has unexpected Boot version {version}")
        if group == "io.github.openfluxgate" and name.endswith("-starter"):
            raise ValueError(f"Additional FluxGate starter: {name}")
        packages.add(f"{group}:{name}@{version}")
        pending.extend(node.get("children", []))
    if not any(p.startswith("org.springframework:spring-core@7.") for p in packages):
        raise ValueError("Missing Spring Framework 7 in the resolved tree")
    return sorted(packages)


def advisories(packages):
    findings = {}
    for start in range(0, len(packages), 30):
        affects = ",".join(packages[start:start + 30])
        for severity in ("high", "critical"):
            # Fixed public endpoint, GET only. The presence of a single finding fails the gate.
            command = ["gh", "api", "--hostname", "github.com", "--method", "GET", "/advisories",
                       "-f", "ecosystem=maven", "-f", "type=reviewed", "-f", "severity=" + severity,
                       "-f", "affects=" + affects, "-f", "per_page=100"]
            rows = json.loads(subprocess.check_output(command, text=True, timeout=90))
            if not isinstance(rows, list):
                raise ValueError("Unexpected advisory API response")
            for row in rows:
                findings[row["ghsa_id"]] = row["html_url"]
    if findings:
        raise ValueError("Unaccepted Boot 4 runtime advisories: " + json.dumps(findings, sort_keys=True))
    print(f"PASS: {len(packages)} resolved Maven coordinates, no GitHub-reviewed high/critical advisories")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tree", type=Path)
    parser.add_argument("verbose", type=Path)
    args = parser.parse_args()
    advisories(check(json.loads(args.tree.read_text()), args.verbose.read_text()))
