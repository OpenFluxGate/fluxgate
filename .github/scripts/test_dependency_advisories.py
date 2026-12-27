import io
import json
import os
import unittest
from email.message import Message
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch
from urllib.error import HTTPError
from xml.etree import ElementTree

from check_dependency_advisories import (
    BOOT2_MANIFEST,
    BOOT3_MANIFEST,
    HTTP_INVOKER,
    LEGACY_STARTERS,
    RUNTIME_EXCEPTION,
    SnapshotNotReady,
    check,
    check_release,
    check_runtime_trees,
    comparison,
    fetch_comparison,
    review_pull_request,
)

SHAS = f"{'a' * 40}...{'b' * 40}"
ENDPOINT = f"https://api.github.com/repositories/7317/dependency-graph/compare/{SHAS}"
BOOT2_IDS = {
    "GHSA-3chg-m5w7-qfv5": "high",
    "GHSA-cx7f-g6mp-7hqm": "high",
    "GHSA-g5vr-rgqm-vf78": "high",
    "GHSA-pc63-qcmh-9cmg": "critical",
    "GHSA-x23c-287f-qqv5": "high",
}
BOOT3_IDS = {"GHSA-j9f9-w8pj-32f8": "critical", "GHSA-pc63-qcmh-9cmg": "critical"}


def findings(identities):
    return [
        {"advisory_ghsa_id": advisory, "severity": severity}
        for advisory, severity in identities.items()
    ]


def mvc(manifest=BOOT2_MANIFEST, version="5.3.39", advisories=BOOT2_IDS):
    return {
        "change_type": "added",
        "manifest": manifest,
        "ecosystem": "maven",
        "name": "org.springframework:spring-webmvc",
        "version": version,
        "package_url": f"pkg:maven/org.springframework/spring-webmvc@{version}",
        "scope": "development",
        "vulnerabilities": findings(advisories),
    }


def page_url(page):
    return f"{ENDPOINT}?per_page=5&page={page}"


class AdvisoryPolicyTest(unittest.TestCase):
    def setUp(self):
        self.invoker = dict(
            RUNTIME_EXCEPTION, change_type="added", vulnerabilities=findings({HTTP_INVOKER: "critical"})
        )
        self.boot2 = mvc()
        self.boot3 = mvc(BOOT3_MANIFEST, "6.2.19", BOOT3_IDS)

    def test_only_the_existing_runtime_exception_is_accepted(self):
        self.assertEqual(1, len(check([self.invoker])))
        self.assertEqual([], check([dict(self.boot2, change_type="removed")]))
        self.assertEqual([], check([]))

    def test_the_closed_mvc_test_advisories_are_blocked_again(self):
        # The seven rows that 0.5.0 accepted for test scope only, until 1 February 2027.
        for row in (self.boot2, self.boot3):
            with self.subTest(manifest=row["manifest"]), self.assertRaisesRegex(ValueError, "outside"):
                check([self.invoker, row])
        with self.assertRaisesRegex(ValueError, "outside") as raised:
            check([self.boot2, self.boot3])
        self.assertEqual(7, str(raised.exception).count("outside approved advisory exceptions"))

    def test_each_dimension_must_match_even_after_an_accepted_occurrence(self):
        for field in ("manifest", "ecosystem", "name", "version", "package_url", "scope"):
            with self.subTest(field=field), self.assertRaisesRegex(ValueError, "outside"):
                check([self.invoker, dict(self.invoker, **{field: "unknown"})])

    def test_new_high_or_critical_is_blocked_in_every_scope(self):
        for severity in ("high", "critical"):
            for scope in ("runtime", "unknown", "development"):
                row = dict(self.boot2, scope=scope, vulnerabilities=findings({"GHSA-0000-0000-0000": severity}))
                with self.subTest(scope=scope, severity=severity), self.assertRaisesRegex(ValueError, "outside"):
                    check([self.invoker, row])
                if scope == "unknown":
                    del row["scope"]
                    with self.assertRaisesRegex(ValueError, "outside"):
                        check([row])

    def test_lower_severities_pass(self):
        self.assertEqual(
            [],
            check([mvc(advisories={"GHSA-0000-0000-0000": "moderate", "GHSA-1111-1111-1111": "low"})]),
        )

    def test_malformed_comparison_fails_closed(self):
        for changes in (
            None, {}, [None], [{}], [dict(self.boot2, scope=None)],
            [dict(self.boot2, change_type="other")], [dict(self.boot2, vulnerabilities=None)],
            [dict(self.boot2, vulnerabilities=[None])], [dict(self.boot2, vulnerabilities=[{}])],
            [mvc(advisories={"bad-id": "critical"})], [mvc(advisories={"GHSA-0000-0000-0000": "unknown"})],
        ):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                check(changes)


def pom_project(artifact, version=None, scope="test"):
    dependency = ""
    if version is not None:
        dependency = (
            "<dependency><groupId>org.springframework</groupId><artifactId>spring-webmvc</artifactId>"
            f"<version>{version}</version><scope>{scope}</scope></dependency>"
        )
    return (
        '<project xmlns="http://maven.apache.org/POM/4.0.0"><groupId>io.github.openfluxgate</groupId>'
        f"<artifactId>{artifact}</artifactId><dependencies>{dependency}</dependencies></project>"
    )


BOOT2_ARTIFACT = "fluxgate-spring-boot2-starter"
BOOT3_ARTIFACT = "fluxgate-spring-boot3-starter"


class ReleaseClosureTest(unittest.TestCase):
    @staticmethod
    def verify(*projects):
        return check_release(io.StringIO("<projects>" + "".join(projects) + "</projects>"))

    def test_both_legacy_starters_without_mvc_pass(self):
        self.verify(pom_project(BOOT2_ARTIFACT), pom_project(BOOT3_ARTIFACT))

    def test_mvc_in_either_starter_reopens_the_advisories_in_any_scope_or_version(self):
        for projects, finding in (
            ((pom_project(BOOT2_ARTIFACT, "5.3.39"), pom_project(BOOT3_ARTIFACT)), BOOT2_ARTIFACT),
            ((pom_project(BOOT2_ARTIFACT), pom_project(BOOT3_ARTIFACT, "6.2.19")), BOOT3_ARTIFACT),
            ((pom_project(BOOT2_ARTIFACT, "5.3.50"), pom_project(BOOT3_ARTIFACT)), BOOT2_ARTIFACT),
            ((pom_project(BOOT2_ARTIFACT), pom_project(BOOT3_ARTIFACT, "7.0.11")), BOOT3_ARTIFACT),
            ((pom_project(BOOT2_ARTIFACT, "5.3.39", "runtime"), pom_project(BOOT3_ARTIFACT)), BOOT2_ARTIFACT),
        ):
            with self.subTest(projects=projects), self.assertRaisesRegex(ValueError, f"reopened.*{finding}"):
                self.verify(*projects)

    def test_unreadable_incomplete_or_foreign_models_are_rejected(self):
        with self.assertRaises(ElementTree.ParseError):
            check_release(io.StringIO("<broken>"))
        for projects in (
            (pom_project(BOOT2_ARTIFACT),),
            (pom_project(BOOT2_ARTIFACT), pom_project(BOOT2_ARTIFACT)),
            (pom_project(BOOT2_ARTIFACT), pom_project("fluxgate-core")),
        ):
            with self.subTest(projects=projects), self.assertRaisesRegex(ValueError, "both legacy"):
                self.verify(*projects)


REPOSITORY = Path(__file__).resolve().parents[2]
MAVEN = {"m": "http://maven.apache.org/POM/4.0.0"}


def repository_pom(manifest):
    return ElementTree.parse(REPOSITORY / manifest).getroot()


def mvc_declarations(pom):
    # Every spring-webmvc element, including profiles, dependencyManagement, and plugin dependencies.
    return [
        dep for dep in pom.iter(f"{{{MAVEN['m']}}}dependency")
        if dep.findtext("m:groupId", namespaces=MAVEN) == "org.springframework"
        and dep.findtext("m:artifactId", namespaces=MAVEN) == "spring-webmvc"
    ]


class RepositoryPolicyTest(unittest.TestCase):
    """Ties the closed MVC advisories to the repository so that they cannot reopen unreviewed."""

    def test_the_policy_names_both_legacy_starters(self):
        self.assertEqual(
            {BOOT2_MANIFEST, BOOT3_MANIFEST}, {f"{starter}/pom.xml" for starter in LEGACY_STARTERS}
        )

    def test_only_the_boot4_starter_declares_spring_webmvc_and_only_for_tests(self):
        modules = repository_pom("pom.xml").findall("m:modules/m:module", MAVEN)
        published = ["pom.xml"] + [
            manifest for manifest in (f"{module.text}/pom.xml" for module in modules)
            if repository_pom(manifest).findtext("m:properties/m:maven.deploy.skip", namespaces=MAVEN) != "true"
        ]
        boot4 = "fluxgate-spring-boot4-starter/pom.xml"
        # Parent, core, Mongo, Redis, three starters, control support, Envoy, and the testkit.
        self.assertEqual(10, len(published))
        for manifest in (BOOT2_MANIFEST, BOOT3_MANIFEST, boot4):
            self.assertIn(manifest, published)
        # Spring Framework 7 has no advisory on the MVC records that 0.5.1 closed in the legacy
        # starters. The Boot 4 BOM manages the version, and only the tests see it.
        declaration, = mvc_declarations(repository_pom(boot4))
        self.assertEqual("test", declaration.findtext("m:scope", namespaces=MAVEN))
        self.assertIsNone(declaration.find("m:version", namespaces=MAVEN))
        with self.assertRaisesRegex(ValueError, "outside"):
            check([mvc(boot4, "7.0.11", BOOT3_IDS)])
        for manifest in published:
            if manifest != boot4:
                with self.subTest(manifest=manifest):
                    self.assertEqual([], mvc_declarations(repository_pom(manifest)))

    def test_no_pin_goes_back_behind_its_security_release(self):
        # The releases that 0.5.1 and 0.7.0 moved to because of an advisory. Newer ones pass.
        tomcat = "org.apache.tomcat.embed"
        for manifest, group, count, oldest in (
            ("fluxgate-envoy-extauth/pom.xml", tomcat, 3, (10, 1, 63)),
            ("fluxgate-samples/pom.xml", tomcat, 3, (10, 1, 63)),
            ("fluxgate-samples/fluxgate-sample-standalone-java11/pom.xml", tomcat, 3, (9, 0, 125)),
            (BOOT3_MANIFEST, "org.springframework.security", 1, (6, 5, 10)),
            ("pom.xml", "org.assertj", 1, (3, 27, 7)),
        ):
            pom = repository_pom(manifest)
            pins = []
            for dep in pom.iter(f"{{{MAVEN['m']}}}dependency"):
                if dep.findtext("m:groupId", namespaces=MAVEN) == group:
                    version = dep.findtext("m:version", namespaces=MAVEN)
                    if version.startswith("${"):
                        version = pom.findtext(f"m:properties/m:{version[2:-1]}", namespaces=MAVEN)
                    pins.append(tuple(int(part) for part in version.split(".")))
            with self.subTest(manifest=manifest, group=group):
                self.assertEqual(count, len(pins))
                self.assertGreaterEqual(min(pins), oldest)


CORE_PATH = "+- io.github.openfluxgate:fluxgate-core:jar:0.5.0:compile"
WEB_PATH = "+- org.springframework:spring-web:jar:5.3.39:compile (optional)"


def runtime_tree(artifact, *paths):
    return "\n".join([f"io.github.openfluxgate:{artifact}:jar:0.5.0", *paths]) + "\n"


class RuntimeTreeTest(unittest.TestCase):
    def test_both_starters_without_runtime_mvc_pass(self):
        boot3 = runtime_tree(BOOT3_ARTIFACT, CORE_PATH)
        check_runtime_trees([runtime_tree(BOOT2_ARTIFACT, CORE_PATH, WEB_PATH), boot3])

    def test_direct_optional_or_transitive_runtime_mvc_is_rejected(self):
        boot3 = runtime_tree(BOOT3_ARTIFACT, CORE_PATH)
        for path in (
            "\\- org.springframework:spring-webmvc:jar:5.3.39:compile",
            "\\- org.springframework:spring-webmvc:jar:5.3.39:compile (optional)",
            "\\- org.example:web-support:jar:1.0:runtime\n"
            "   \\- org.springframework:spring-webmvc:jar:5.3.39:runtime",
            # Verbose output of a transitive copy hidden by the starter's own test declaration.
            "\\- org.springframework.boot:spring-boot-starter-web:jar:2.7.18:compile\n"
            "   \\- (org.springframework:spring-webmvc:jar:5.3.31:compile - omitted for conflict with 5.3.39)",
        ):
            with self.subTest(path=path), self.assertRaisesRegex(ValueError, "outside test scope"):
                check_runtime_trees([runtime_tree(BOOT2_ARTIFACT, CORE_PATH, path), boot3])

    def test_missing_duplicate_foreign_or_filtered_trees_are_rejected(self):
        boot2 = runtime_tree(BOOT2_ARTIFACT, CORE_PATH)
        for trees in (
            [],
            [boot2],
            [boot2, boot2],
            [boot2, runtime_tree("fluxgate-core", CORE_PATH)],
            [boot2, ""],
            [boot2, runtime_tree(BOOT3_ARTIFACT)],
        ):
            with self.subTest(trees=trees), self.assertRaisesRegex(ValueError, "one complete runtime"):
                check_runtime_trees(trees)


class MarketplaceHandoffTest(unittest.TestCase):
    def test_only_successful_full_checks_emit_a_deduplicated_sorted_list_or_explicit_empty_result(self):
        with TemporaryDirectory() as temp:
            event = Path(temp, "event.json")
            output = Path(temp, "output")
            base, head = SHAS.split("...")
            event.write_text(json.dumps({
                "repository": {"id": 7317},
                "pull_request": {"base": {"sha": base}, "head": {"sha": head}},
            }))
            environment = {
                "GITHUB_EVENT_PATH": str(event), "GITHUB_OUTPUT": str(output),
                "GITHUB_API_URL": "https://api.github.com", "GITHUB_TOKEN": "test-token",
            }
            with (
                patch.dict(os.environ, environment),
                patch("check_dependency_advisories.fetch_comparison") as fetch,
            ):
                invoker = dict(
                    RUNTIME_EXCEPTION, change_type="added", vulnerabilities=findings({HTTP_INVOKER: "critical"})
                )
                fetch.return_value = ([invoker, invoker], 2)
                review_pull_request()
                expected_ids = HTTP_INVOKER
                self.assertEqual(f"approved_ghsas={expected_ids}\n", output.read_text())
                fetch.assert_called_once_with(ENDPOINT, "test-token")

                fetch.return_value = ([], 1)
                review_pull_request()
                expected_output = f"approved_ghsas={expected_ids}\napproved_ghsas=none\n"
                self.assertEqual(expected_output, output.read_text())

                fetch.return_value = ([invoker, mvc()], 1)
                with self.assertRaisesRegex(ValueError, "unaccepted advisories"):
                    review_pull_request()
                self.assertEqual(expected_output, output.read_text())


class Page(io.BytesIO):
    status = 200

    def __init__(self, data, link=None, snapshot_warning=None):
        super().__init__(json.dumps(data).encode())
        self.headers = Message()
        if link:
            self.headers["Link"] = link
        if snapshot_warning:
            self.headers["X-GitHub-Dependency-Graph-Snapshot-Warnings"] = snapshot_warning


class ComparisonTest(unittest.TestCase):
    def test_retrieves_and_checks_a_new_finding_on_the_last_page(self):
        next_links = f'<{page_url(2)}>; rel="next", <{page_url(2)}>; rel="last"'
        early = mvc(advisories={"GHSA-1111-1111-1111": "low"})
        late = mvc(advisories={"GHSA-0000-0000-0000": "high"})
        opener = Mock()
        opener.open.side_effect = [Page([early], next_links), Page([late])]
        rows, pages = comparison(ENDPOINT, "test-token", opener)
        self.assertEqual(2, pages)
        self.assertEqual([page_url(1), page_url(2)], [call.args[0].full_url for call in opener.open.call_args_list])
        self.assertEqual([], check(rows[:1]))
        with self.assertRaisesRegex(ValueError, "GHSA-0000"):
            check(rows)

    def test_rejects_missing_page_malformed_payload_and_wrong_comparison_links(self):
        for page in (
            Page({}, None),
            Page([], f'<{page_url(4)}>; rel="next"'),
            Page([], f'<{page_url(2)}>; rel="last"'),
            Page([], f'<{page_url(2).replace("7317", "7318")}>; rel="next"'),
            Page([], f'<{page_url(2).replace("https://", "http://")}>; rel="next"'),
            Page([], f'<{page_url(2).replace(SHAS, SHAS[::-1])}>; rel="next"'),
        ):
            opener = Mock()
            opener.open.return_value = page
            with self.subTest(page=page), self.assertRaises(ValueError):
                comparison(ENDPOINT, "test-token", opener)
            opener.open.assert_called_once()

    @patch("check_dependency_advisories.time.sleep")
    @patch("check_dependency_advisories.build_opener")
    def test_persistent_second_page_failure_fails_closed_after_bounded_retries(self, build_opener, sleep):
        first_page_link = f'<{page_url(2)}>; rel="next", <{page_url(2)}>; rel="last"'
        failure = HTTPError(page_url(2), 503, "unavailable", {}, None)
        build_opener.return_value.open.side_effect = [
            item for _ in range(3) for item in (Page([mvc()], first_page_link), failure)
        ]
        with self.assertRaises(HTTPError):
            fetch_comparison(ENDPOINT, "test-token")
        self.assertEqual(6, build_opener.return_value.open.call_count)
        self.assertEqual(2, sleep.call_count)

    @patch("check_dependency_advisories.time.sleep")
    @patch("check_dependency_advisories.build_opener")
    def test_snapshot_warnings_retry_the_complete_diff_and_never_accept_partial_rows(self, build_opener, sleep):
        next_link = f'<{page_url(2)}>; rel="next"'
        build_opener.return_value.open.side_effect = [
            Page([mvc()], next_link),
            Page([], snapshot_warning="pending"),
            Page([], snapshot_warning="pending"),
            Page([], snapshot_warning="pending"),
        ]
        with self.assertRaises(SnapshotNotReady):
            fetch_comparison(ENDPOINT, "test-token")
        urls = [call.args[0].full_url for call in build_opener.return_value.open.call_args_list]
        self.assertEqual([page_url(1), page_url(2), page_url(1), page_url(1)], urls)
        self.assertEqual(2, sleep.call_count)

    @patch("check_dependency_advisories.time.sleep")
    @patch("check_dependency_advisories.build_opener")
    def test_retries_successfully_after_snapshot_warning(self, build_opener, sleep):
        build_opener.return_value.open.side_effect = [Page([], snapshot_warning="pending"), Page([mvc()])]
        self.assertEqual(([mvc()], 1), fetch_comparison(ENDPOINT, "test-token"))
        sleep.assert_called_once_with(5)


if __name__ == "__main__":
    unittest.main()
