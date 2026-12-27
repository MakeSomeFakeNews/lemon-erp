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
from decimal import Decimal, ROUND_HALF_UP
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
        "warehouseId": 1, "bizDate": today, "bizType": "OTHER", "items": [{"materialId": material, "qty": 3}]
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

    # 未设置默认方式的出库单，在发运时补录运费并选择月结。
    out = request("/scm/salesOut", {
        "partnerId": customer, "warehouseId": 1, "bizDate": today,
        "items": [{"materialId": material, "qty": 1, "price": 113}]
    })
    shipment = request("/scm/shipment", {
        "tradeDocId": out, "carrier": "SELF", "carrierSupplierId": carrier, "freight": 16,
        "freightSettle": "MONTHLY"
    })
    path = f"/scm/shipment/{shipment}"
    if request(path).get("freightSettle") != "MONTHLY":
        raise RuntimeError("发运单未保存月结")
    request(path + "/ship", {})
    detail = request(path)
    if detail.get("freightSettle") != "MONTHLY" or not detail.get("freightBillId") or detail.get("freightIoId"):
        raise RuntimeError("发运结算方式与运费单据不一致")


def check_sales(request):
    """仅用于新建的本地测试库，核对非库存型销售、订单立项和服务收费预览。"""
    today = date.today().isoformat()
    code = uuid4().hex[:10].upper()
    request("/scm/customer", {"code": code, "name": code})
    customer = request("/scm/customer?keyword=" + code)["records"][0]["id"]
    request("/wms/material", {
        "code": code, "name": code, "category": "FINISHED", "unit": "次", "productType": "STANDARD", "isVirtual": 1
    })
    material = request("/wms/material?keyword=" + code + "&virtual=true")["records"][0]
    if material.get("isVirtual") != 1 or material.get("productType") != "STANDARD":
        raise RuntimeError("库存属性与产品类型须独立")
    order = request("/scm/sales/order", {
        "partnerId": customer, "warehouseId": 1, "orderDate": today, "invoiceKind": "SPECIAL_9",
        "items": [{"materialId": material["id"], "qty": 1, "price": 109}]
    })
    request(f"/scm/sales/order/{order}/approve", {})
    project = request("/pm/project", {
        "code": code, "name": code, "type": "DELIVERY", "salesOrderId": order, "planStart": today, "planEnd": today
    })
    detail = request(f"/pm/project/{project}")
    if detail["contractAmount"] != 109 or detail["taxRate"] != 9:
        raise RuntimeError("项目未继承订单含税金额和发票类型税率")
    item = request(f"/scm/sales/order/{order}")["items"][0]["id"]
    out = request("/scm/salesOut", {
        "orderId": order, "warehouseId": 1, "bizDate": today, "items": [{"orderItemId": item, "qty": 1}]
    })
    if request(f"/scm/salesOut/{out}").get("wmsDocId") is not None:
        raise RuntimeError("纯非库存型销售不应创建仓库出库单")
    # 分别验证省略税率、手工填写 0 和手工覆盖账套默认值。
    rate = Decimal(request("/system/biz-rule/values?keys=scm.defaultTaxRate")["scm.defaultTaxRate"])
    default_tax = (113 * rate / (100 + rate)).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
    taxes = {}
    for amount, override, expected in [(113, None, default_tax), (101, 0, 0), (106, 6, 6)]:
        ticket = request("/crm/ticket", {"customerId": customer, "type": "REPAIR", "priority": "URGENT", "title": code})
        charge = {"amount": amount, "billDate": today}
        if override is not None:
            charge["taxRate"] = override
        request(f"/crm/ticket/{ticket}/charge", charge)
        taxes[ticket] = expected
    bills = request(f"/fin/bill/ar?partnerId={customer}")["records"]
    if {b["sourceType"] for b in bills} != {"TICKET", "SALES_OUT"}:
        raise RuntimeError("销售或服务收费应收单缺失")
    actual_taxes = {b["sourceId"]: Decimal(str(b["taxAmount"])) for b in bills if b["sourceType"] == "TICKET"}
    if actual_taxes != taxes:
        raise RuntimeError("服务工单的默认税率或手工指定税率未正确生效")
    ids = ",".join(str(b["id"]) for b in bills)
    preview = request(f"/fin/bill/ar/voucher/preview/{ids}")
    if len(preview) != len(bills):
        raise RuntimeError("预览未按单据拆分")
    request(f"/fin/bill/ar/voucher/{ids}", {})
    posted = request(f"/fin/bill/ar?partnerId={customer}")["records"]

    def entries(doc):
        return [(e["accountCode"], e["accountName"], e["debit"], e["credit"]) for e in doc["entries"]]

    expected = {p["billId"]: entries(p) for p in preview}
    for bill in posted:
        actual = request(f"/fin/voucher/{bill['voucherId']}")
        if entries(actual) != expected[bill["id"]]:
            raise RuntimeError("科目预览与生成的凭证不一致")


def check(delivery=False, sales=False):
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
            if sales:
                check_sales(lambda path, payload=None: request(path, token, payload))
                print(f"{engine} 非库存型销售、项目税率和制证预览检查通过")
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
    parser.add_argument("--sales", action="store_true", help="在一次性测试库新增非库存型销售、项目、服务收费并制证")
    args = parser.parse_args()
    check(args.delivery, args.sales)
