#!/usr/bin/env python3
"""Talks to the MCP server over stdio the way Claude Desktop does: initialize, list tools, call two of them.

Usage: python scripts/mcp_smoke.py [path/to/ro-einvoice-agent.jar]
company_lookup makes one real request to ANAF's public register (CUI 4267117, a public institution).
"""
import json
import subprocess
import sys

sys.stdout.reconfigure(encoding="utf-8")  # Windows consoles default to a legacy code page
jar = sys.argv[1] if len(sys.argv) > 1 else "target/ro-einvoice-agent.jar"
proc = subprocess.Popen(["java", "-jar", jar, "mcp"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                        stderr=subprocess.DEVNULL, text=True, encoding="utf-8")
next_id = 0


def send(method, params=None, notify=False):
    global next_id
    msg = {"jsonrpc": "2.0", "method": method}
    if params is not None:
        msg["params"] = params
    if not notify:
        next_id += 1
        msg["id"] = next_id
    proc.stdin.write(json.dumps(msg) + "\n")
    proc.stdin.flush()
    if notify:
        return None
    while True:
        line = proc.stdout.readline()
        if not line:
            raise SystemExit("server closed stdout")
        reply = json.loads(line)
        if reply.get("id") == next_id:
            return reply


init = send("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                           "clientInfo": {"name": "smoke", "version": "1"}})
print("server:", init["result"]["serverInfo"])
send("notifications/initialized", notify=True)
tools = send("tools/list", {})["result"]["tools"]
print("tools:", [t["name"] for t in tools])

xml = open("samples/case-13.xml", encoding="utf-8").read()
res = send("tools/call", {"name": "validate_invoice", "arguments": {"ublXml": xml}})
print("validate_invoice:", json.loads(res["result"]["content"][0]["text"])["valid"])

broken = xml.replace("<cbc:CityName>SECTOR3</cbc:CityName>", "<cbc:CityName>Bucuresti</cbc:CityName>")
res = send("tools/call", {"name": "validate_invoice", "arguments": {"ublXml": broken}})
report = json.loads(res["result"]["content"][0]["text"])
print("validate_invoice (broken):", report["valid"], [v["ruleId"] for v in report["violations"]])

res = send("tools/call", {"name": "company_lookup", "arguments": {"cui": "RO4267117"}})
found = json.loads(res["result"]["content"][0]["text"])
print("company_lookup:", found["status"], found.get("company", {}).get("name"),
      found.get("company", {}).get("address", {}).get("city"))
proc.terminate()
