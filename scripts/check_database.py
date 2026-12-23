#!/usr/bin/env python3
"""在本机新初始化的 PostgreSQL 或 MySQL 测试库验证打包后的应用，依赖 DB_URL、DB_USERNAME、DB_PASSWORD。"""
import argparse
import json
import os
import re
import socket
import subprocess
import tempfile
import time
from datetime import date
from pathlib import Path
from uuid import uuid4
from urllib.request import Request, urlopen

JAR = Path(__file__).resolve().parents[1] / "lemon-admin/build/libs/lemon-erp.jar"


def check_delivery(request):
    """仅在一次性测试库执行。分两批出库，验证订单默认值、出库覆盖和应付归属（#199）。"""
    suffix = uuid4().hex[:10].upper()
    today = date.today().isoformat()

    def create(path, prefix, **fields):
        code = prefix + suffix
        request(path, {"code": code, "name": code, **fields})
        return request(path + "?keyword=" + code)["records"][0]["id"]

    material = create("/wms/material", "M", unit="个", category="FINISHED", batchEnabled=0, serialEnabled=0)
    customer = create("/scm/customer", "C", paymentDays=30)
    carrier = create("/scm/supplier", "S", paymentDays=30, logistics=1)
    stock = request("/wms/in", {
        "warehouseId": 1, "bizDate": today, "bizType": "OTHER", "items": [{"materialId": material, "qty": 2}]
    })
    request(f"/wms/in/{stock}/confirm", {})
    order = request("/scm/sales/order", {
        "partnerId": customer, "warehouseId": 1, "orderDate": today, "freightSettle": "CASH",
        "items": [{"materialId": material, "qty": 2, "price": 113, "taxRate": 13}]
    })
    request(f"/scm/sales/order/{order}/approve", {})
    item = request(f"/scm/sales/order/{order}")["items"][0]["id"]

    def ship(**freight):
        notice = request("/scm/delivery", {
            "orderId": order, "warehouseId": 1, "items": [{"orderItemId": item, "qty": 1}]
        })
        path = f"/scm/delivery/{notice}"
        detail = request(path)
        if detail.get("freightSettle") != "CASH":
            raise RuntimeError("发货通知未继承订单的现付方式")
        request(path + "/pick", {"picks": [{"deliveryItemId": detail["items"][0]["id"], "qty": 1}]})
        doc = request(path + "/ship", {"carrierSupplierId": carrier, **freight})
        return request(f"/scm/salesOut/{doc}")

    account = next(a["accountId"] for a in request("/fin/cash-account/options") if a["usable"])
    cash = ship(freight=20, freightAccountId=account)
    if cash.get("freightSettle") != "CASH" or cash.get("freightBillId") or not cash.get("freightIoId"):
        raise RuntimeError("现付运费应生成支出单且不挂应付")
    expense = request(f"/fin/io/{cash['freightIoId']}")
    if expense["items"][0]["categoryName"] != "销售运费" or float(expense["amount"]) != 20:
        raise RuntimeError("销售运费支出类别或金额异常")
    monthly = ship(freight=12, freightSettle="MONTHLY")
    bills = request(f"/fin/bill/ap?partnerId={carrier}")["records"]
    if (monthly.get("freightSettle") != "MONTHLY" or monthly.get("freightIoId") or len(bills) != 1
            or bills[0]["id"] != monthly.get("freightBillId") or float(bills[0]["amount"]) != 12):
        raise RuntimeError("承运商应付应当仅包含第二批的月结运费")


def check(delivery=False):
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
        data = json.dumps(payload).encode() if payload is not None else None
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
            if delivery:
                check_delivery(lambda path, payload=None: request(path, token, payload))
                print(f"{engine} 分批拣货出库、现付支出和月结应付检查通过")
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--delivery", action="store_true", help="在一次性测试库新增订单、库存和运费单据，检查拣货出库")
    check(parser.parse_args().delivery)
