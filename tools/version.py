"""Read the root Maven version, check release inputs and optionally prepare a bump."""
import argparse
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
VERSION = r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}"
POMS = ("pom.xml", "yekdb-jdbc/pom.xml", "yekdb-launcher/pom.xml")

# These files embed the application version outside Maven (including plain javac
# entry points). Match only the application field, never library or disk versions.
FIELDS = {
    "src/main/java/com/yekdb/cli/command/VersionCommand.java": 'String VERSION = "{}"',
    "src/main/java/com/yekdb/client/ClientMain.java": "yekdb-client-{}.jar",
    "src/main/resources/yekdb.properties": "yekdb.version={}",
    "src/test/java/com/yekdb/cli/CliApplicationTest.java": '.contains("{}")',
    "src/test/java/com/yekdb/cli/CliIntegrationTest.java": '.contains("{}")',
    "src/test/java/com/yekdb/cli/command/VersionCommandTest.java": '.contains("{}")',
    "src/test/java/com/yekdb/compatibility/V2BaselineCompatibilityTest.java":
        'assertEquals("{}", VersionCommand.VERSION)',
    "yekdb-launcher/packaging/windows/setup.ps1": "$version = '{}'",
    "yekdb-launcher/src/main/java/com/yekdb/launcher/service/BundledRuntimeService.java":
        'version.isBlank() ? "{}" : version',
    "yekdb-launcher/src/main/resources/fxml/launcher.fxml": 'text="YEKDB {}"',
}


def pom_version(file):
    value = ET.parse(ROOT / file).getroot().findtext("{*}version", "").strip()
    if not re.fullmatch(VERSION, value):
        raise SystemExit(f"Invalid project version in {file}: expected X.Y.Z")
    return value


def main():
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--set", dest="bump", metavar="X.Y.Z", help="update all release inputs")
    mode.add_argument("--tag", help="require this Git tag to match the project version")
    args = parser.parse_args()
    current = pom_version(POMS[0])
    version = current if args.bump is None else args.bump
    if not re.fullmatch(VERSION, version):
        parser.error("version must be X.Y.Z")
    if args.tag is not None and args.tag != "v" + current:
        parser.error(f"expected v{current}, got {args.tag!r}")

    edits = {}
    for file in POMS:
        old = pom_version(file)
        if old != current and not args.bump:
            parser.error(f"{file} has {old}, expected {current}")
        path = ROOT / file
        data = path.read_bytes()
        field = f"<version>{old}</version>".encode()
        if data.count(field) != 1:
            parser.error(f"ambiguous project version in {file}")
        edits[path] = data.replace(field, f"<version>{version}</version>".encode())
    for file, template in FIELDS.items():
        path = ROOT / file
        data = path.read_bytes()
        pattern = re.escape(template).replace(re.escape("{}"), VERSION).encode()
        updated, matches = re.subn(pattern, lambda _: template.format(version).encode(), data)
        if matches != 1:
            parser.error(f"expected one application version in {file}, found {matches}")
        if updated != data and not args.bump:
            parser.error(f"{file} does not match {current}. Run tools/version.py --set {current}")
        edits[path] = updated
    if args.bump:
        for path, data in edits.items():
            if path.read_bytes() != data:
                path.write_bytes(data)
    print(version)


if __name__ == "__main__":
    main()
