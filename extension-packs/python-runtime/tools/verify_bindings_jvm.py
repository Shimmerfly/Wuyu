"""Exercise generated Wuyu wrappers against a real desktop JVM via JPype.

This checks JVM method/constructor contracts; it does not emulate Android or
claim that Chaquopy starts on a device. Run after binding generation.
"""
from __future__ import annotations

import argparse
import importlib.util
from pathlib import Path
import sys
import types

import jpype


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--classes", type=Path, required=True)
    parser.add_argument("--stdlib", type=Path, required=True)
    parser.add_argument("--generated", type=Path, required=True)
    parser.add_argument("--jvm", type=Path, required=True)
    args = parser.parse_args()
    jpype.startJVM(str(args.jvm), classpath=[str(args.classes), str(args.stdlib)])
    java = types.ModuleType("java")
    java.jclass = jpype.JClass
    sys.modules["java"] = java
    spec = importlib.util.spec_from_file_location("wuyu_generated", args.generated)
    assert spec and spec.loader
    bindings = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(bindings)

    rule = bindings.TextRule("message")
    assert rule.matches("a message b") and not rule.matches("else")
    exact = bindings.TextRule("MESSAGE", bindings.StringMatchType.Equals, True)
    assert exact.matches("message") and not exact.matches("a message")
    scope = bindings.IntRange(3)
    assert scope.matches(3) and not scope.matches(4)
    access = bindings.AccessFlagsMatcher(1)
    assert access.matches(9) and not access.matches(8)

    # These calls previously failed because Kotlin emitted only a full-arity Java method.
    cls = bindings.ClassMatcher(class_name="java.lang.String", using_strings=["hello", exact])
    method = bindings.MethodMatcher(name="onCreate", param_count=1, using_strings=["hello"])
    field = bindings.FieldMatcher(name="content", type="java.lang.String")
    assert cls._to_java().getClass().getName() == "dev.ujhhgtg.wekit.wuyudex.query.matchers.ClassMatcher"
    assert method._to_java().getClass().getName() == "dev.ujhhgtg.wekit.wuyudex.query.matchers.MethodMatcher"
    assert field._to_java().getClass().getName() == "dev.ujhhgtg.wekit.wuyudex.query.matchers.FieldMatcher"
    assert cls.get_strings()[1].matches("message")
    collection = bindings.MethodsMatcher()
    collection.add(method)
    collection.count_min(1)
    collection.match_type(bindings.MatchType.Contains)
    assert collection._to_java().getEntries().size() == 1
    # Fluent aliases and collections still unwrap to the native Wuyu matcher objects.
    cls.methods(collection)
    method.declared_class(cls)
    assert method.get_owner_rule()._to_java().equals(cls._to_java())
    print("JVM_BINDINGS_OK: defaults, enums, fluent calls, typed collections, snake-case inherited methods")


if __name__ == "__main__":
    main()
