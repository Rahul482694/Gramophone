#!/usr/bin/env python3
"""Adds the emulator test harness to a checkout that does not have it yet.

Used by the baseline job to run the same tour against unmodified upstream code:
it adds the instrumentation runner and the two test dependencies, nothing else.
"""
import sys

path = sys.argv[1] if len(sys.argv) > 1 else "app/build.gradle.kts"
source = open(path).read()

if "testInstrumentationRunner" not in source:
    anchor = '        buildConfigField(\n            "boolean",\n            "IS_GOOGLEPLAY",\n            "false"\n        )'
    if anchor not in source:
        print("could not find the defaultConfig anchor", file=sys.stderr)
        sys.exit(1)
    source = source.replace(
        anchor,
        anchor + '\n        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"',
    )

if "androidx.test:uiautomator" not in source:
    anchor = '    testImplementation("junit:junit:4.13.2")'
    if anchor not in source:
        print("could not find the dependencies anchor", file=sys.stderr)
        sys.exit(1)
    source = source.replace(
        anchor,
        '    androidTestImplementation("androidx.test:runner:1.6.2")\n'
        '    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")\n' + anchor,
    )

open(path, "w").write(source)
print("patched", path)
