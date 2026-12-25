#!/usr/bin/env python3
"""
CI/CD Chaos Quality Gate CLI for API Resilience Engine v2.

Authenticates to the Control Plane, launches a Game-Day Playbook, waits for
completion, evaluates the resulting Resilience Score against --min-score,
writes a Markdown report to $GITHUB_STEP_SUMMARY (when present), and exits
non-zero if the gate fails.

Uses Python standard library only (zero external dependencies).
"""

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request


def http_json(method, url, body=None, token=None, timeout=15):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    headers = {"Accept": "application/json"}
    if data is not None:
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = resp.read().decode("utf-8")
        return json.loads(raw) if raw else {}


def wait_for_control_plane(base_url, timeout_sec):
    deadline = time.time() + timeout_sec
    while time.time() < deadline:
        try:
            res = http_json("GET", f"{base_url}/actuator/health", timeout=5)
            if res.get("status") == "UP":
                return True
        except Exception:
            pass
        time.sleep(2)
    return False


def write_summary(playbook_key, run, min_score, passed):
    lines = [
        f"## Chaos Quality Gate — {'PASS' if passed else 'FAIL'}",
        "",
        "| Field | Value |",
        "| :--- | :--- |",
        f"| **Playbook** | `{playbook_key}` ({run.get('name', '')}) |",
        f"| **Mode** | `{run.get('mode', 'STANDARD')}` |",
        f"| **Status** | `{run.get('status', 'UNKNOWN')}` |",
        f"| **Resilience Score** | **{run.get('resilienceScore', 0)}/100** (min required: `{min_score}`) |",
        f"| **Summary** | {run.get('summary', '—')} |",
        "",
    ]
    md = "\n".join(lines)
    print(md)
    summary_path = os.getenv("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as f:
            f.write(md + "\n")


def main():
    parser = argparse.ArgumentParser(description="Run a Chaos Engineering Quality Gate against the Control Plane.")
    parser.add_argument("--base-url", default=os.getenv("CONTROL_PLANE_URL", "http://localhost:8080"))
    parser.add_argument("--username", default=os.getenv("CHAOS_GATE_USER", "engineer"))
    parser.add_argument("--password", default=os.getenv("CHAOS_GATE_PASSWORD", "engineer123"))
    parser.add_argument("--playbook", default="AB_DB_POOL_SHOWDOWN")
    parser.add_argument("--min-score", type=int, default=70)
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()

    base_url = args.base_url.rstrip("/")
    print(f"[chaos-gate] Waiting for Control Plane at {base_url}...")
    if not wait_for_control_plane(base_url, 60):
        print("[chaos-gate] ERROR: Control Plane did not become healthy in time.", file=sys.stderr)
        return 2

    login = http_json("POST", f"{base_url}/api/auth/login", {
        "username": args.username,
        "password": args.password,
    })
    token = login.get("token")
    if not token:
        print("[chaos-gate] ERROR: Failed to obtain JWT token.", file=sys.stderr)
        return 2

    print(f"[chaos-gate] Launching playbook {args.playbook}...")
    run = http_json("POST", f"{base_url}/api/playbooks/run", {"playbookKey": args.playbook}, token=token)
    run_id = run["id"]

    deadline = time.time() + args.timeout
    while time.time() < deadline:
        run = http_json("GET", f"{base_url}/api/playbooks/runs/{run_id}", token=token)
        status = run.get("status")
        print(f"[chaos-gate] Run #{run_id} status={status} stage={run.get('currentStage')}")
        if status in ("COMPLETED", "FAILED", "STOPPED"):
            break
        time.sleep(3)

    score = int(run.get("resilienceScore") or 0)
    passed = run.get("status") == "COMPLETED" and score >= args.min_score
    write_summary(args.playbook, run, args.min_score, passed)
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
