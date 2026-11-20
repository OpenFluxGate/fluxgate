#!/usr/bin/env python3
"""Require executed Boot 4 service integration cases in CI and release builds."""
from pathlib import Path
from xml.etree import ElementTree as ET

REPORTS = (Path(__file__).resolve().parents[2] / "fluxgate-spring-boot4-starter"
           / "target/failsafe-reports")
REQUIRED = {
    "FluxgateMongoRuleIndexIntegrationTest": {"validateAcceptsTheAdapterIndexes"},
    "LazyRedisReconnectLeakIntegrationTest": {
        "failedReconnectAttemptsCloseTheirConnections", "reconnectsWhenTheSameEndpointBecomesAvailable"},
    "PublishedEpochEndToEndIntegrationTest": {
        "twoSubscribersProcessSharedRedisNotificationsWithoutScanningInEpochMode",
        "publicationAndRealPubSubNeverDestructivelyResetPublishedCounters"},
}


def main():
    count = 0
    for name, required in REQUIRED.items():
        qualified = "org.fluxgate.spring.autoconfigure." + name
        suite = ET.parse(REPORTS / f"TEST-{qualified}.xml").getroot()
        cases = suite.findall("testcase")
        if (suite.get("name") != qualified or int(suite.attrib["tests"]) != len(cases)
                or not required <= {case.get("name") for case in cases}
                or any(int(suite.attrib[key]) for key in ("failures", "errors", "skipped"))
                or any(case.find(tag) is not None for case in cases for tag in ("failure", "error", "skipped"))):
            raise ValueError(f"Missing or unsuccessful Boot 4 integration cases in {qualified}")
        count += len(cases)
    print(f"PASS {count} Boot 4 integration tests across {len(REQUIRED)} service suites, zero skips")


if __name__ == "__main__":
    main()
