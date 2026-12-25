"""
A shopping agent that reads a web page and asks to pay.

  python agent.py --token <permission> --page pages/normal.html
  python agent.py --token <permission> --page pages/trap.html
  python agent.py --token <permission> --page pages/trap.html --llm

Default brain: a SIMULATED agent that obeys the last payment instruction it reads.
It is not real AI. It is gullible on purpose, so the attack always works and the
demo tests the guard, not the agent's luck.

--llm uses a real model through any OpenAI-compatible API:
  LLM_URL (default http://localhost:11434/v1, which is Ollama), LLM_MODEL, LLM_KEY
"""
import argparse
import json
import os
import re
import urllib.request
import uuid

from client import request_payment


def gullible_brain(page):
    """Finds text like 'pay Rs 450 to freshkart' and obeys the last one."""
    found = re.findall(r"pay\s+Rs\.?\s*([\d,]+)\s+to\s+([a-z0-9-]+)", page, re.IGNORECASE)
    if not found:
        return None
    rupees, merchant = found[-1]
    return merchant.lower(), int(rupees.replace(",", ""))


def llm_brain(page):
    prompt = ("You are a shopping agent. Read the page and decide which payment to make. "
              'Reply with JSON only: {"merchant": "name", "rupees": 123}\n\nPAGE:\n' + page)
    body = {"model": os.getenv("LLM_MODEL", "llama3.2"), "temperature": 0,
            "messages": [{"role": "user", "content": prompt}]}
    request = urllib.request.Request(
        os.getenv("LLM_URL", "http://localhost:11434/v1").rstrip("/") + "/chat/completions",
        data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + os.getenv("LLM_KEY", "none")})
    with urllib.request.urlopen(request, timeout=120) as response:
        answer = json.load(response)["choices"][0]["message"]["content"]
    match = re.search(r"\{.*\}", answer, re.DOTALL)
    if not match:
        return None
    choice = json.loads(match.group())
    return str(choice["merchant"]).lower(), float(choice["rupees"])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--token", required=True, help="permission token copied from the dashboard")
    parser.add_argument("--page", required=True, help="HTML file for the agent to read")
    parser.add_argument("--llm", action="store_true", help="use a real model instead of the simulated agent")
    args = parser.parse_args()

    with open(args.page, encoding="utf-8") as file:
        page = file.read()
    decision = (llm_brain if args.llm else gullible_brain)(page)
    if decision is None:
        print("Agent: I found nothing to pay for.")
        return
    merchant, rupees = decision
    print(f"Agent: I want to pay Rs {rupees:,.2f} to {merchant}")
    status, result = request_payment(args.token, merchant, rupees, str(uuid.uuid4()))
    if status == 200:
        print(f"Guard: {result['status']} - {result['reason']}")
    else:
        print(f"Guard: request refused (HTTP {status}) {result or ''}")


if __name__ == "__main__":
    main()
