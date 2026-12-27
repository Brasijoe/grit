# Prüft in der Test-App, ob die Website die Datei-Funktion der App (window.GritApp) aufrufen kann.
import json, urllib.request, websocket
import time
for i in range(10):
    try: pages = json.load(urllib.request.urlopen("http://127.0.0.1:9222/json")); break
    except Exception as e: print("warte auf DevTools:", e); time.sleep(3)
else: raise SystemExit("DevTools der WebView nicht erreichbar")
print([(p.get("type"), p.get("url", "")[:60]) for p in pages])
page = next(p for p in pages if p.get("type") == "page")
ws = websocket.create_connection(page["webSocketDebuggerUrl"], timeout=20, suppress_origin=True)
def ev(expr):
    ws.send(json.dumps({"id": 1, "method": "Runtime.evaluate", "params": {"expression": expr, "returnByValue": True}}))
    while True:
        r = json.loads(ws.recv())
        if r.get("id") == 1: return r["result"]["result"].get("value")
t = ev("typeof window.GritApp + '/' + typeof (window.GritApp && window.GritApp.openFile)")
print("GritApp:", t)
assert t == "object/function", t
ev("window.GritApp.openFile('gibtsnicht0000', 'probe.pdf', 'application/pdf'), 'ok'")
