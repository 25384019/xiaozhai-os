#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""XiaoZhaiOS 部署配置静态校验器（无需 Docker 守护进程）。

为什么需要它：本项目的部署切片在**没有 Docker**的机器上交付，只能做静态
校验。`docker compose config` 能证明语法/插值/合并正确，但不能证明"发布端口
只绑回环""核心不依赖可选组件""镜像不是 latest"这类**验收约束**。本脚本把
这些约束变成可重复执行的断言，任何人改完 compose 都能一条命令自查。

用法：
    # 有 docker + compose 插件（推荐）
    python docs/deployment/tools/check-deploy.py --docker

    # 只有独立 compose 二进制
    python docs/deployment/tools/check-deploy.py \
        --compose-bin "C:/tools/docker-compose.exe"

    # 完全离线：先把 config 输出存成文件，再离线校验
    docker compose config > core.yaml
    docker compose -f docker-compose.yml -f docker-compose.extras.yml \
        --profile extras config > extras.yaml
    python docs/deployment/tools/check-deploy.py \
        --rendered-core core.yaml --rendered-extras extras.yaml

退出码：0 = 全部通过；1 = 有 FAIL（会逐条打印）。
依赖：Python 3.8+ / PyYAML（仅此一项，非标准库）。
"""

import argparse
import os
import re
import shutil
import subprocess
import sys
import tempfile

try:
    import yaml
except ImportError:
    print("FATAL: 需要 PyYAML（pip install pyyaml）")
    sys.exit(2)

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.dirname(os.path.abspath(__file__)))))
CORE = os.path.join(ROOT, "docker-compose.yml")
EXTRAS = os.path.join(ROOT, "docker-compose.extras.yml")
ENV_EXAMPLE = os.path.join(ROOT, ".env.example")

CORE_SERVICES = {"mysql", "backend", "frontend"}
EXTRAS_SERVICES = {"qdrant", "adminer"}
# 必须**出现**的 env 键（后端真实读取 + compose 关键项）
REQUIRED_ENV_KEYS = [
    "DB_URL", "DB_USERNAME", "DB_PASSWORD",
    "APP_MASTER_KEY", "APP_STORAGE_ROOT", "APP_OUTBOUND_ALLOWLIST",
    "MYSQL_ROOT_PASSWORD", "FRONTEND_BIND", "QDRANT_IMAGE",
]
# 其中必须有非空占位值的键。APP_OUTBOUND_ALLOWLIST 刻意留空 = 默认全阻断，
# 留空是安全语义而不是遗漏，所以不要求在 NON_EMPTY_KEYS 里。
NON_EMPTY_ENV_KEYS = [k for k in REQUIRED_ENV_KEYS if k != "APP_OUTBOUND_ALLOWLIST"]

results = []


def check(name, ok, detail=""):
    results.append((bool(ok), name, detail))
    print(("PASS  " if ok else "FAIL  ") + name + (("  -> " + detail) if detail else ""))


def load_yaml_text(text, label):
    try:
        return yaml.safe_load(text), None
    except Exception as exc:  # noqa: BLE001
        return None, f"{label}: {exc}"


def run_compose(binary, args, env_file=".env.example", env=None):
    """执行 compose config，返回 (stdout, stderr, code)。

    env_file 固定用 .env.example：它是"文档化的模板"，保证校验结果不依赖
    开发者本地 .env 的内容（否则每个人跑出来的断言结果都不一样）。
    """
    cmd = binary.split() + ["--env-file", env_file] + args
    proc = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, env=env)
    return proc.stdout, proc.stderr, proc.returncode


def collect_compose_references(texts):
    """从 compose 原文里抽取 ${VAR} / ${VAR:-default} 的 VAR 名。"""
    names = set()
    for text in texts:
        for match in re.finditer(r"\$\{([A-Za-z_][A-Za-z0-9_]*)", text):
            names.add(match.group(1))
    return names


def parse_env_example(path):
    values = {}
    if not os.path.exists(path):
        return None
    with open(path, "r", encoding="utf-8-sig") as handle:
        for raw in handle:
            line = raw.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, _, value = line.partition("=")
            values[key.strip()] = value.strip()
    return values


def check_ports_loopback(doc, label):
    problems = []
    for service_name, service in (doc.get("services") or {}).items():
        for port in service.get("ports") or []:
            if isinstance(port, dict):
                host_ip = port.get("host_ip")
                published = str(port.get("published", ""))
            else:
                # 短语法 "127.0.0.1:5173:8080" 或 "5173:8080"
                parts = str(port).split(":")
                if len(parts) == 3:
                    host_ip, published = parts[0], parts[1]
                elif len(parts) == 2:
                    host_ip, published = None, parts[0]
                else:
                    host_ip, published = None, ""
            if host_ip != "127.0.0.1":
                problems.append(f"{label}/{service_name}:{published} host_ip={host_ip!r}")
    return problems


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--docker", action="store_true",
                        help="使用 `docker compose` 插件执行 config")
    parser.add_argument("--compose-bin", default=None,
                        help="独立 compose 可执行文件路径")
    parser.add_argument("--rendered-core", default=None,
                        help="已保存的 core config 输出文件")
    parser.add_argument("--rendered-extras", default=None,
                        help="已保存的 core+extras config 输出文件")
    args = parser.parse_args()

    if not (os.path.exists(CORE) and os.path.exists(EXTRAS) and os.path.exists(ENV_EXAMPLE)):
        print("FATAL: 在仓库根目录找不到 docker-compose.yml / "
              "docker-compose.extras.yml / .env.example")
        return 2

    with open(CORE, encoding="utf-8") as handle:
        core_text = handle.read()
    with open(EXTRAS, encoding="utf-8") as handle:
        extras_text = handle.read()

    # ---------- 1. 原文 YAML 语法 ----------
    core_doc, err = load_yaml_text(core_text, "docker-compose.yml")
    check("docker-compose.yml 是合法 YAML", err is None, err or "")
    extras_doc, err = load_yaml_text(extras_text, "docker-compose.extras.yml")
    check("docker-compose.extras.yml 是合法 YAML", err is None, err or "")

    core_doc = core_doc or {}
    extras_doc = extras_doc or {}

    # ---------- 2. compose config（语法+插值+合并） ----------
    rendered_core = rendered_extras = None
    if args.rendered_core and args.rendered_extras:
        with open(args.rendered_core, encoding="utf-8") as handle:
            rendered_core = handle.read()
        with open(args.rendered_extras, encoding="utf-8") as handle:
            rendered_extras = handle.read()
        check("读取离线 rendered core 文件", True, args.rendered_core)
        check("读取离线 rendered extras 文件", True, args.rendered_extras)
    else:
        binary = None
        if args.compose_bin:
            binary = args.compose_bin
        elif args.docker:
            docker = shutil.which("docker")
            binary = (docker + " compose") if docker else None
        else:
            exe = shutil.which("docker-compose")
            binary = exe

        if not binary:
            print("FATAL: 找不到 compose 可执行文件。请用 --docker / --compose-bin / "
                  "--rendered-core+--rendered-extras 三种方式之一。")
            return 2

        rendered_core, err_core, code_core = run_compose(
            binary, ["-f", "docker-compose.yml", "config"])
        check("docker compose config（core）退出码 0", code_core == 0,
              (err_core.strip().splitlines() or [""])[-1])
        rendered_extras, err_extras, code_extras = run_compose(
            binary,
            ["-f", "docker-compose.yml", "-f", "docker-compose.extras.yml",
             "--profile", "extras", "config"])
        check("docker compose config（core+extras）退出码 0", code_extras == 0,
              (err_extras.strip().splitlines() or [""])[-1])

        # fail-closed：缺主密钥 / 数据库口令时必须拒绝渲染配置，不允许静默
        # 回退到 application.yml 的内置开发主密钥（安全审计 S-1 的部署侧防线）。
        with tempfile.NamedTemporaryFile("w", suffix=".env", delete=False,
                                         encoding="utf-8") as handle:
            empty_env = handle.name
        try:
            clean_env = {k: v for k, v in os.environ.items()
                         if k not in ("APP_MASTER_KEY", "DB_PASSWORD",
                                      "MYSQL_ROOT_PASSWORD")}
            _, err_missing, code_missing = run_compose(
                binary, ["-f", "docker-compose.yml", "config"],
                env_file=empty_env, env=clean_env)
            check("缺少 APP_MASTER_KEY / DB_PASSWORD 时 compose 拒绝启动（fail-closed）",
                  code_missing != 0 and "required variable" in (err_missing or ""),
                  (err_missing.strip().splitlines() or [""])[-1])
        finally:
            os.unlink(empty_env)

    if not rendered_core or not rendered_extras:
        print("FATAL: 没有拿到 rendered config 输出，后续结构断言无法执行")
        return 1

    check("config 输出无插值告警（变量未定义）",
          "variable is not set" not in (rendered_core + rendered_extras))

    rendered_core_doc, err = load_yaml_text(rendered_core, "rendered core")
    check("rendered core 可解析", err is None, err or "")
    rendered_extras_doc, err = load_yaml_text(rendered_extras, "rendered extras")
    check("rendered extras 可解析", err is None, err or "")
    rendered_core_doc = rendered_core_doc or {}
    rendered_extras_doc = rendered_extras_doc or {}

    core_services = set((rendered_core_doc.get("services") or {}).keys())
    extras_services = set((rendered_extras_doc.get("services") or {}).keys())
    check("core 渲染结果恰好是 {mysql, backend, frontend}",
          core_services == CORE_SERVICES, str(sorted(core_services)))
    check("可选组件不在 core 渲染结果里",
          not (core_services & EXTRAS_SERVICES), str(sorted(core_services & EXTRAS_SERVICES)))
    check("extras 渲染结果 = core + {qdrant, adminer}",
          extras_services == CORE_SERVICES | EXTRAS_SERVICES, str(sorted(extras_services)))

    # ---------- 3. 镜像固定（无 latest、带具体版本） ----------
    for label, doc in (("core", rendered_core_doc), ("extras", rendered_extras_doc)):
        for name, service in (doc.get("services") or {}).items():
            image = service.get("image") or ""
            if not image:
                check(f"{label}/{name} 有 image 声明", False, "缺失 image")
                continue
            tag = image.rsplit(":", 1)[-1] if ":" in image.split("/")[-1] else ""
            check(f"{label}/{name} 镜像未使用 latest", tag.lower() != "latest", image)
            check(f"{label}/{name} 镜像标签含版本号",
                  bool(re.search(r"\d", tag)), image)

    # ---------- 4. 端口只绑回环 ----------
    problems = check_ports_loopback(rendered_core_doc, "core")
    check("core 所有发布端口绑定 127.0.0.1", not problems, "; ".join(problems))
    problems = check_ports_loopback(rendered_extras_doc, "extras")
    check("extras 所有发布端口绑定 127.0.0.1", not problems, "; ".join(problems))

    # ---------- 4.1 前端反向代理的安全与协议项 ----------
    # compose 的 config 输出会把 "$" 再转义成 "$$"，所以这里用宽松匹配：
    # 只断言关键指令存在，真正的插值正确性由"无 variable is not set 告警"保证。
    nginx_content = ((rendered_core_doc.get("configs") or {})
                     .get("frontend_nginx_conf") or {}).get("content", "")
    check("nginx 配置已内联（非空）", bool(nginx_content.strip()), f"{len(nginx_content)} chars")
    for needle, label in (
        ("client_max_body_size 55m", "上传体积与后端 55MB 对齐"),
        ('Content-Security-Policy "sandbox"', "文件回放加 CSP sandbox（缓解 M-1）"),
        ("X-Content-Type-Options", "nosniff 响应头"),
        ("proxy_buffering", "SSE 关闭缓冲"),
        ("/index.html", "SPA 回退"),
    ):
        check(f"nginx 含 {label}", needle in nginx_content, needle)
    check("nginx 变量已在 compose 中转义（$$host/$$uri）",
          "$$host" in core_text and "$$uri" in core_text)

    # ---------- 5. 数据库/后端不发布端口 ----------
    for name in ("mysql", "backend"):
        service = (rendered_core_doc.get("services") or {}).get(name) or {}
        check(f"{name} 不发布宿主端口", not service.get("ports"),
              str(service.get("ports")))

    # ---------- 6. 网络隔离 ----------
    networks = rendered_core_doc.get("networks") or {}
    data_net = networks.get("data") or {}
    check("data 网络 internal: true（无出站）", data_net.get("internal") is True,
          str(data_net))
    mysql_nets = set(((rendered_core_doc.get("services") or {}).get("mysql") or {}).get("networks") or {})
    check("mysql 只接入 data 网络", mysql_nets == {"data"}, str(sorted(mysql_nets)))

    # ---------- 7. 核心不依赖可选组件 ----------
    def depends_on_names(service):
        dep = service.get("depends_on") or {}
        return set(dep.keys()) if isinstance(dep, dict) else set(dep)

    for name in CORE_SERVICES:
        service = (core_doc.get("services") or {}).get(name) or {}
        deps = depends_on_names(service)
        check(f"核心服务 {name} 不依赖 extras 组件",
              not (deps & EXTRAS_SERVICES), str(sorted(deps)))

    # ---------- 8. extras 每个服务都带 profiles ----------
    for name, service in (extras_doc.get("services") or {}).items():
        check(f"extras 服务 {name} 声明 profiles: [extras]",
              "extras" in (service.get("profiles") or []), str(service.get("profiles")))

    # ---------- 9. .env.example 与 compose 引用的变量一致 ----------
    env_values = parse_env_example(ENV_EXAMPLE)
    check(".env.example 可解析", env_values is not None)
    env_values = env_values or {}

    referenced = collect_compose_references([core_text, extras_text])
    missing = sorted(name for name in referenced if name not in env_values)
    check(".env.example 覆盖 compose 引用的全部变量", not missing, ",".join(missing))

    missing_required = [k for k in REQUIRED_ENV_KEYS if k not in env_values]
    check(".env.example 包含全部关键变量名", not missing_required,
          ",".join(missing_required))
    missing_required = [k for k in NON_EMPTY_ENV_KEYS if not env_values.get(k)]
    check("关键变量在 .env.example 中有占位值", not missing_required,
          ",".join(missing_required))

    # 不得含真实凭据形态：AWS/GitHub/OpenAI/私钥/长十六进制
    secret_patterns = [
        (r"AKIA[0-9A-Z]{16}", "AWS AccessKey"),
        (r"gh[pousr]_[A-Za-z0-9]{20,}", "GitHub token"),
        (r"sk-[A-Za-z0-9]{20,}", "OpenAI key"),
        (r"-----BEGIN [A-Z ]*PRIVATE KEY-----", "私钥"),
        (r"\b[0-9a-fA-F]{40,}\b", "疑似长十六进制密钥"),
    ]
    leaked = []
    for key, value in env_values.items():
        if not value:
            continue
        for pattern, label in secret_patterns:
            if re.search(pattern, value):
                leaked.append(f"{key}({label})")
    check(".env.example 不含真实凭据特征", not leaked, ",".join(leaked))

    db_url = env_values.get("DB_URL", "")
    check("DB_URL 保留 forceConnectionTimeZoneToSession=true",
          "forceConnectionTimeZoneToSession=true" in db_url, db_url[:60] + "...")
    check("DB_URL 保留 utf8mb4 编码参数",
          "characterEncoding=utf8" in db_url, db_url[:60] + "...")

    # ---------- 10. 后端环境变量与 application.yml 对齐 ----------
    backend_env = ((rendered_core_doc.get("services") or {}).get("backend") or {}).get("environment") or {}
    for key in ("DB_URL", "DB_USERNAME", "DB_PASSWORD", "APP_MASTER_KEY",
                "APP_STORAGE_ROOT", "APP_OUTBOUND_ALLOWLIST"):
        check(f"backend 容器注入 {key}", key in backend_env, str(backend_env.get(key, "<missing>"))[:40])

    passed = sum(1 for ok, _, _ in results if ok)
    total = len(results)
    print("\n==== 汇总：%d/%d 通过 ====" % (passed, total))
    if passed != total:
        print("存在 FAIL 项，见上方逐条输出。")
        return 1
    print("全部静态断言通过；注意：这不等于容器真的能起来（需 Docker 实测）。")
    return 0


if __name__ == "__main__":
    sys.exit(main())