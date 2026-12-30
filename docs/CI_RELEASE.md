# YEKDB CI and release

[The shared workflow](../.github/workflows/ci-release.yml) runs on pull requests into
main, pushes to main or ci/**, manual runs and tags starting with v. Branches,
pull requests and manual runs only build and verify. A push of a matching vX.Y.Z
tag is the only event that can publish.

## Prepare a release

From the repository root with Python 3, run `python3 tools/version.py` to read the
project version from pom.xml and validate the other Maven modules, CLI, launcher
and test expectations. To change the version, run `python3 tools/version.py --set X.Y.Z`
with the desired numeric version. This updates the working tree without creating a
commit or tag. Review the diff and update any user-facing documentation.
Dependency versions and storage formats stay unchanged.

Optionally write `docs/Releases/YEKDB_X.Y.Z_Release_Notes.md`. GitHub generates
notes if the file is absent or empty. Commit and review the changes before tagging.

## Publish

From the tested commit run the following in Bash. Only push a new, unused version.

```bash
version=$(python3 tools/version.py) &&
git tag -a "v$version" -m "YEKDB $version" &&
git push origin "refs/tags/v$version"
```

The workflow checks the tag against the root POM before building. It runs the
core, JDBC and launcher tests, the packaged application smoke test and the soak
test. Windows x64 and Apple silicon builds run on their respective platforms.
Verification checks four JARs, the EXE, the DMG and three SHA-256 lists.
Only the publish job can write repository contents. It uses the existing tag
and creates a new release without replacing an existing one.
