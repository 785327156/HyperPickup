#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""给反编译后的 AndroidManifest.xml 注入 versionCode / versionName。

背景：本 APK 的 AndroidManifest.xml 原本不含这两个属性（版本号只在 apktool.yml
的 versionInfo 里），而 apktool 3.0.3 回编译时不会把 yml 的 versionInfo 写回
Manifest —— 实测改了 yml 装出来仍是旧版本号。所以在 Manifest 上直接写死。
"""
import re
import sys

p = sys.argv[1]
code = sys.argv[2]
name = sys.argv[3]

s = open(p, encoding="utf-8").read()

if 'android:versionCode=' in s:
    s = re.sub(r'android:versionCode="[^"]*"', 'android:versionCode="%s"' % code, s)
    s = re.sub(r'android:versionName="[^"]*"', 'android:versionName="%s"' % name, s)
    print("replaced existing version attrs")
else:
    old = 'package="com.github.hyperpickup"'
    assert s.count(old) == 1, s.count(old)
    new = ('package="com.github.hyperpickup" android:versionCode="%s" '
           'android:versionName="%s"' % (code, name))
    s = s.replace(old, new, 1)
    print("injected version attrs")

open(p, "w", encoding="utf-8").write(s)
