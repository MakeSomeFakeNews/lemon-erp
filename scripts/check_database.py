#!/usr/bin/env python3
"""在本机新初始化的 PostgreSQL 或 MySQL 测试库验证打包后的应用，依赖 DB_URL、DB_USERNAME、DB_PASSWORD。"""
import json
import os
import re
import socket
import subprocess
import tempfile
import time
from pathlib import Path
from urllib.request import Request, urlopen

JAR = Path(__file__).resolve().parents[1] / "lemon-admin/build/libs/lemon-erp.jar"


def check():
    match = re.fullmatch(r"jdbc:(postgresql|mysql)://(?:127[.]0[.]0[.]1|localhost):[0-9]+/[\w-]+(?:[?].*)?", os.environ["DB_URL"])
    if not match:
        raise ValueError("仅对本机 PostgreSQL 或 MySQL 临时测试库运行")
    engine = match.group(1)
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    base = f"http://127.0.0.1:{port}/api"

    def request(path, token=None, payload=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        data = json.dumps(payload).encode() if payload else None
        with urlopen(Request(base + path, data, headers), timeout=10) as response:
            body = json.load(response)
        if body["code"] != 200:
            raise RuntimeError(f"{path} 请求失败，返回码 {body['code']}")
        return body["data"]

    with tempfile.TemporaryDirectory() as folder:
        proc = subprocess.Popen([
            "java", "-jar", str(JAR), "--server.address=127.0.0.1", f"--server.port={port}",
            "--spring.profiles.active=dev", "--lemon.cache.type=memory", "--lemon.tenant.enabled=true",
            "--lemon.job.enabled=false", "--lemon.bi.etl-cron=-"
        ], cwd=folder)
        try:
            for _ in range(90):
                if proc.poll() is not None:
                    raise RuntimeError("应用提前退出")
                try:
                    request("/auth/config")
                    break
                except OSError:
                    time.sleep(1)
            else:
                raise TimeoutError("应用启动超时")
            token = request("/auth/login", payload={
                "tenantName": "柠檬科技", "username": "admin", "password": "admin123"
            })["token"]
            if not request("/auth/menus", token):
                raise RuntimeError("初始菜单为空")
            for path in ("/workflow/model", "/wms/material", "/scm/sales/order", "/scm/delivery", "/scm/shipment"):
                page = request(path + "?current=1&size=2", token)
                if not isinstance(page["records"], list) or len(page["records"]) > 2:
                    raise RuntimeError(f"{path} 分页异常")
            print(f"{engine} 启动、登录、租户菜单和分页检查通过")
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


if __name__ == "__main__":
    check()
