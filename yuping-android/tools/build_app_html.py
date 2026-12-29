#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
从原型 HTML 生成 App 专用 HTML：只保留手机框（.screen）里的内容，
去掉左侧流程导航、手机外壳、右侧页面说明与状态栏。

用法：
    python3 yb-android/tools/build_app_html.py ../../羽乒赛务-v85.html ../app/src/main/assets/index.html
"""
import sys, os

src, dst = sys.argv[1], sys.argv[2]
html = open(src, encoding='utf-8').read()

core_start = html.index('<div class="navbar">')
core_end_mark = '<div class="overlay" id="overlay"></div>'
core_end = html.index(core_end_mark) + len(core_end_mark)
core = html[core_start:core_end]

head_end = html.index('<body>')
head = html[:head_end]

# 页面开头：body 直接挂 .screen，并永久启用 App 全屏样式
new_body = '<body class="is-app">\n<div class="screen">\n' + core + '\n</div>\n'

tail_start = html.index('<script>', core_end)
tail = html[tail_start:]

# App 内不再渲染左侧导航与右侧说明（函数内部已做空值保护）
lines = tail.split('\n')
out = []
for ln in lines:
    if 'railList' in ln and 'addEventListener' in ln:
        continue
    if "callAndroidHost" in ln:
        pass
    out.append(ln)
tail = '\n'.join(out)

open(dst, 'w', encoding='utf-8').write(head + new_body + tail)
print('built', dst, os.path.getsize(dst), 'bytes')
