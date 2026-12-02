#!/usr/bin/env python3
"""
LOCAL DEV seed: load sample master data from the company rate workbook (wages.xlsx) through the
real API, so every row goes through validation, Maker-Checker and the audit log.

  * Places            -> created by hr.dev (MAIN_HR)
  * Employees         -> created by hr.dev from the attendance sheet
  * Vehicles          -> created by hr.dev from the driver sheet header
  * Job rates (LW...) -> PROPOSED by wages.dev (WAGES_MAKER); stay PENDING for a Finance approver
  * Extra work (BGA)  -> PROPOSED by wages.dev
  * Transport (BGT)   -> NOT imported: the driver sheet is free-form (see report); enter via UI.

Nothing from the workbook is written into the repository. Safe to re-run (existing rows skipped).
Optional --approve-as finance.dev approves this run's proposals with a different user (4-eyes),
for local demos only.

Usage:
  python infra/scripts/seed_from_wages_xlsx.py --xlsx sample-data/wages.xlsx [--effective-from 2026-12-01]
Requires: pip install openpyxl ; docker compose up -d ; backend running on :8080
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from decimal import Decimal
from fractions import Fraction

try:
    import openpyxl
except ImportError:  # pragma: no cover
    sys.exit("openpyxl is required: pip install openpyxl")

API = "http://localhost:8080"
KEYCLOAK = "http://localhost:8081/realms/payroll"
DEV_PASSWORD = "Dev-Only-Passw0rd!"

# Place codes are proposals: the workbook has section titles, not codes. Confirm with HR.
PLACES = {
    "MAIN_FACTORY": ("Main Factory", "ADDITIVE"),
    "BINKAMA": ("Binkama Store", "ADDITIVE"),
    "SANKAPALA": ("Sankapala Drying Floor", "ADDITIVE"),
    "JANDURA_DRYING": ("Jandura Drying Floor", "ADDITIVE"),
    "SOORIYAWEWA": ("Sooriyawewa Drying Floor", "ADDITIVE"),
    "JANDURA_HUSK": ("Jandura Husk Cutting Center", "COST_INCLUSIVE"),
    "GODAKAWELA_HUSK": ("Godakawela Husk Cutting Center", "COST_INCLUSIVE"),
}
# The attendance sheet's own place is read from its header at runtime (see attendance_place()).
JOB_PREFIX_TO_PLACE = {"LWAGP": "MAIN_FACTORY", "LWBNK": "BINKAMA", "LWSKP": "SANKAPALA", "LWJDR": "JANDURA_DRYING"}

# Main-factory (LWAGP) section timer groups.
#   001-011 BULK, 012-019 MACHINE, 020-026 PACKING  -> confirmed by the business (2026-12-02)
#   027-038                                          -> recommended; revisable while PENDING
# GENERAL = no section stop time: paid against the place's shift rule instead.
LWAGP_RECOMMENDED = {27: "BULK", 28: "GENERAL", 29: "BULK", 30: "BULK", 31: "BULK", 32: "BULK",
                     33: "PACKING", 34: "GENERAL", 35: "GENERAL", 36: "PACKING", 37: "GENERAL", 38: "GENERAL"}


def lwagp_section(number: int) -> tuple[str, bool]:
    """(section group, confirmed?)"""
    if 1 <= number <= 11:
        return "BULK", True
    if 12 <= number <= 19:
        return "MACHINE", True
    if 20 <= number <= 26:
        return "PACKING", True
    return LWAGP_RECOMMENDED.get(number, "GENERAL"), False


# Wage blocks the workbook gives without job codes get new codes (system-proposed, see report).
UNCODED_BLOCKS = {  # title keyword -> (place code, new job-code prefix)
    "sooriyawewa": ("SOORIYAWEWA", "LWSRW"),
    "jandura husk": ("JANDURA_HUSK", "LWJHC"),
    "godakawela husk": ("GODAKAWELA_HUSK", "LWGHC"),
}
WORD_NUMBERS = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5}


# ---------------------------------------------------------------------------- helpers
class Api:
    def __init__(self, username: str):
        self.username = username
        self.token = self._token(username)

    @staticmethod
    def _token(username: str) -> str:
        data = urllib.parse.urlencode({"grant_type": "password", "client_id": "payroll-dev-cli",
                                       "username": username, "password": DEV_PASSWORD}).encode()
        with urllib.request.urlopen(f"{KEYCLOAK}/protocol/openid-connect/token", data, timeout=15) as r:
            return json.load(r)["access_token"]

    def call(self, method: str, path: str, body: dict | None = None):
        req = urllib.request.Request(API + path, method=method,
                                     data=None if body is None else json.dumps(body).encode(),
                                     headers={"Authorization": f"Bearer {self.token}",
                                              "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                raw = r.read()
                return r.status, (json.loads(raw) if raw else None)
        except urllib.error.HTTPError as e:
            raw = e.read()
            try:
                return e.code, json.loads(raw)
            except ValueError:
                return e.code, {"detail": raw.decode(errors="replace")}


def to_cents_fraction(value) -> tuple[int, int]:
    """Exact rupees -> cents fraction (num, den). Excel numbers arrive as floats; repr() gives the
    shortest round-trip decimal text, which Decimal/Fraction then handle exactly."""
    d = Decimal(repr(value)) if isinstance(value, float) else Decimal(str(value))
    f = Fraction(d) * 100
    return f.numerator, f.denominator


def to_cents(value) -> int:
    num, den = to_cents_fraction(value)
    if den != 1:
        raise ValueError(f"{value!r} is not a whole number of cents")
    return num


def clean(text) -> str:
    return re.sub(r"\s+", " ", str(text or "")).strip()


# ---------------------------------------------------------------------------- workbook parsing
def parse_job_rates(wb):
    ws = wb["factory & centers"]
    rates = []
    for row in ws.iter_rows(min_row=1, max_col=8, values_only=True):
        code = clean(row[0])
        if not re.fullmatch(r"LW[A-Z]{3}\d{3}", code):
            continue
        category, desc, full, allowance, basic = clean(row[1]), clean(row[2]), row[4], row[5], row[7]
        place = JOB_PREFIX_TO_PLACE.get(code[:5])
        if place is None:
            continue
        group, confirmed = ("CENTER_SHIFT", False) if place != "MAIN_FACTORY" else lwagp_section(int(code[5:]))
        rates.append(dict(jobCode=code, place=place, sectionTimerGroup=group, confirmed=confirmed,
                          description=f"{category}: {desc}"[:300], basicCents=to_cents(basic),
                          allowanceCents=to_cents(allowance), fullDailyCents=to_cents(full), costMode="ADDITIVE"))
    return rates


def parse_uncoded_blocks(wb):
    """Calculation blocks without job codes (e.g. 'Jandura Husk Cutting Center'). Each column becomes a
    new job code. Cost mode is read from the block itself: Total Cost == Daily Wages -> COST_INCLUSIVE,
    Gross Salary == Daily Wages -> ADDITIVE."""
    ws = wb["factory & centers"]
    titles = [r for r in range(1, ws.max_row + 1)
              if clean(ws.cell(r + 1, 1).value).lower() == "labour wages calculation"]
    rates, problems = [], []
    for idx, title_row in enumerate(titles):
        title = clean(ws.cell(title_row, 1).value)
        key = next((k for k in UNCODED_BLOCKS if k in title.lower()), None)
        if key is None:
            problems.append(f"{title}: no code prefix configured")
            continue
        place, prefix = UNCODED_BLOCKS[key]
        end = titles[idx + 1] if idx + 1 < len(titles) else title_row + 25
        labels = {clean(ws.cell(r, 1).value).lower(): r for r in range(title_row + 1, end)}
        header_row = next(r for r in range(title_row + 2, end) if any(ws.cell(r, c).value for c in range(3, 9)))
        seen, number = set(), 0
        for col in range(3, 9):
            daily = ws.cell(labels.get("daily wages", 0), col).value if "daily wages" in labels else None
            if daily is None:
                continue
            header = clean(ws.cell(header_row, col).value) or f"Column {col}"
            basic = ws.cell(labels["basic salary"], col).value
            allowance = ws.cell(labels["allowance"], col).value
            gross = ws.cell(labels["gross salary"], col).value
            total = ws.cell(labels["total cost"], col).value
            mode = "COST_INCLUSIVE" if total == daily else "ADDITIVE" if gross == daily else None
            if mode is None:
                problems.append(f"{title} / {header}: cannot tell cost mode (daily {daily}, gross {gross}, total {total})")
                continue
            number += 1
            label = header + (" (cost-inclusive alternative)" if header in seen else "")
            seen.add(header)
            rates.append(dict(jobCode=f"{prefix}{number:03d}", place=place, sectionTimerGroup="CENTER_SHIFT",
                              confirmed=False, description=f"{title}: {label}"[:300], basicCents=to_cents(basic),
                              allowanceCents=to_cents(allowance), fullDailyCents=to_cents(daily), costMode=mode))
    return rates, problems


def parse_extra_work(wb):
    ws = wb["extra work"]
    rows = [r for r in ws.iter_rows(min_row=6, max_col=3, values_only=True)]
    tasks, skipped = [], []
    current = None
    for code, desc, amount in rows:
        code, desc = clean(code), clean(desc)
        if re.fullmatch(r"BGA\d{2,3}", code):
            current = {"code": code, "desc": desc, "amount": amount, "variants": [], "notes": []}
            tasks.append(current)
        elif current is not None and desc:
            if amount is not None:
                current["variants"].append((desc, amount))
            elif current["amount"] is None and re.search(r"\d", desc):
                current["notes"].append(desc)  # a rule we cannot express as one rate
            else:
                current["desc"] = f"{current['desc']} {desc}"
    proposals = []
    for t in tasks:
        entries = [(None, t["desc"], t["amount"])] if t["amount"] is not None else []
        entries += [(v, f"{t['desc']} - {v}", a) for v, a in t["variants"]]
        for note in t["notes"]:
            # Headcount-tiered pools, e.g. "Production One person -300 Rs Two person -400 Rs each ...":
            # one TEAM_POOL variant per headcount; the pool is split equally (2 people -> 200 each).
            tiers = re.findall(r"\b(one|two|three|four|five)\s+persons?\s*-\s*(\d+)", note, re.IGNORECASE)
            if not tiers:
                skipped.append(f"{t['code']}: '{note}' (rule not understood; enter manually)")
                continue
            area = clean(note[:re.search(r"\b(one|two|three|four|five)\s+person", note, re.IGNORECASE).start()])
            for word, amount in tiers:
                n = WORD_NUMBERS[word.lower()]
                variant = f"{area} - {n} person{'s' if n > 1 else ''}".strip(" -")
                entries.append((variant, f"{t['desc']} - {variant} (pool split equally)", int(amount)))
        for variant, desc, amount in entries:
            text = desc.lower()
            body = {"taskCode": t["code"], "variant": variant, "description": desc[:300]}
            num, den = to_cents_fraction(amount)
            if "per hour" in text:
                body.update(payType="HOURLY", rateCentsNum=num, rateCentsDen=den)
            elif "pool split equally" not in text and re.search(r"per pcs|1 bag|rate per|per person", text):
                unit = ("BAG" if "bag" in text and "1 bag" in text else
                        "SIEVER" if "sever" in text else
                        "BLOWER" if "blower" in text else
                        "PERSON" if "per person" in text else "PIECE")
                body.update(payType="PIECE_RATE", pieceUnit=unit, rateCentsNum=num, rateCentsDen=den)
            else:
                if den != 1:
                    raise ValueError(f"{t['code']}: pool amount {amount!r} is not whole cents")
                body.update(payType="TEAM_POOL", poolCents=num)
            proposals.append(body)
    return proposals, skipped


def parse_vehicles(wb):
    """Fleet labels and per-class capacities from the driver sheet header, e.g. 'LQ -2020/3030' with
    'Capacity Dry Material KG' / 'Capacity Wet Liters' rows below. Returns (reg, class, model, dry, wet)."""
    ws = wb["driver wages"]
    rows = {clean(ws.cell(r, 2).value).lower(): r for r in range(4, 12)}
    dry_row, wet_row = rows.get("capacity dry material kg"), rows.get("capacity wet liters")
    vehicles = []
    for col in range(1, 30):
        header = clean(ws.cell(5, col).value)
        groups = re.findall(r"\b(L[A-Z])\s*-?\s*([\d/]+)", header)
        if not groups:
            continue
        dry = ws.cell(dry_row, col + 1).value if dry_row else None
        wet = ws.cell(wet_row, col + 1).value if wet_row else None
        for prefix, numbers in groups:
            cls = prefix if prefix in ("LQ", "LP") else "LN_LJ"
            for number in filter(None, numbers.split("/")):
                vehicles.append((f"{prefix} {number}", cls, number,
                                 int(dry) if isinstance(dry, (int, float)) else None,
                                 int(wet) if isinstance(wet, (int, float)) else None))
    return vehicles


def attendance_place(wb):
    """Place named in the attendance sheet header, e.g. 'XYZ CUTTING CENTER' -> ('XYZ_CUTTING', 'Xyz Cutting Center')."""
    ws = wb["Sheet1"]
    for r in range(1, 7):
        title = clean(ws.cell(r, 1).value) or clean(ws.cell(r, 2).value)
        if re.search(r"CENTER|CENTRE|FACTORY|FLOOR|STORE", title.upper()) and "LTD" not in title.upper():
            code = re.sub(r"[^A-Z0-9]+", "_", re.sub(r"\s+(CENTER|CENTRE)$", "", title.upper())).strip("_")[:20]
            return code, title.title()
    raise SystemExit("Could not find the place name in the attendance sheet header")


def parse_employees(wb):
    ws = wb["Sheet1"]
    header_found, employees = False, []
    for row in ws.iter_rows(max_col=3, values_only=True):
        if not header_found:
            header_found = clean(row[1]).upper() == "EPF NO"
            continue
        epf, name = clean(row[1]), clean(row[2])
        if epf and name:
            epf = epf[:-2] if epf.endswith(".0") else epf
            employees.append((epf, name))
    return employees


# ---------------------------------------------------------------------------- main
def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--xlsx", required=True)
    ap.add_argument("--effective-from", default=dt.date.today().isoformat())
    ap.add_argument("--approve-as", help="LOCAL DEMO ONLY: approve this run's proposals as this user")
    args = ap.parse_args()

    wb = openpyxl.load_workbook(args.xlsx, read_only=True, data_only=True)
    hr, maker = Api("hr.dev"), Api("wages.dev")
    review: list[str] = []

    # Places
    attendance_code, attendance_name = attendance_place(wb)
    PLACES.setdefault(attendance_code, (attendance_name, "COST_INCLUSIVE"))
    _, existing = hr.call("GET", "/api/v1/places?includeInactive=true")
    place_ids = {p["code"]: p["id"] for p in existing}
    for code, (name, mode) in PLACES.items():
        if code not in place_ids:
            status, body = hr.call("POST", "/api/v1/places", {"code": code, "name": name, "costMode": mode})
            if status != 201:
                print(f"place {code}: {status} {body}")
                return 1
            place_ids[code] = body["id"]
            print(f"+ place {code} ({mode})")
    review.append(f"{attendance_code}: COST_INCLUSIVE and WEEKLY pay cycle, by analogy with the other "
                  "husk/cutting centers (decision 2026-12-02); change in Places / Employees if wrong.")

    # Employees from the attendance sheet (all belong to the place named in its header)
    created = 0
    for epf, name in parse_employees(wb):
        status, body = hr.call("POST", "/api/v1/employees", {"epfNo": epf, "fullName": name,
                               "homePlaceId": place_ids[attendance_code], "payCycle": "WEEKLY"})
        if status == 201:
            created += 1
        elif status != 409:
            print(f"employee {epf}: {status} {body.get('detail')}")
    print(f"+ employees: {created} created (pay cycle WEEKLY assumed; NIC/bank to be added by HR)")

    # Vehicles
    for reg, cls, model, dry, wet in parse_vehicles(wb):
        status, body = hr.call("POST", "/api/v1/vehicles", {"regNo": reg, "vehicleClass": cls, "modelCode": model,
                                                           "dryKgCap": dry, "wetLiterCap": wet})
        if status not in (201, 409):
            print(f"vehicle {reg}: {status} {body.get('detail')}")
    review.append("Vehicle registration numbers are the fleet labels from the driver sheet; confirm full numbers.")

    # Job rates: coded rows + new codes for the uncoded calculation blocks
    proposals = []
    revised = 0
    recommended: dict[str, list[str]] = {}
    uncoded, problems = parse_uncoded_blocks(wb)
    for r in parse_job_rates(wb) + uncoded:
        place_id = place_ids[r.pop("place")]
        confirmed = r.pop("confirmed")
        body = dict(r, placeId=place_id, effectiveFrom=args.effective_from)
        _, current = maker.call("GET", f"/api/v1/rates/job?code={r['jobCode']}&placeId={place_id}")
        same = [c for c in current if c["effectiveFrom"] == args.effective_from and c["review"]["status"] != "REJECTED"]
        if same:
            c = same[0]
            # Apply section-group decisions to proposals still waiting for review (normal Maker revise).
            if (c["review"]["status"] == "PENDING" and c["review"]["proposedBy"] == maker.username
                    and c["sectionTimerGroup"] != r["sectionTimerGroup"]):
                status, resp = maker.call("PUT", f"/api/v1/rates/job/{c['id']}",
                                          dict(body, rowVersion=c["review"]["rowVersion"]))
                revised += status == 200
                if status != 200:
                    print(f"revise {r['jobCode']}: {status} {resp.get('detail')}")
        else:
            status, resp = maker.call("POST", "/api/v1/rates/job", body)
            if status != 201:
                print(f"job rate {r['jobCode']}: {status} {resp.get('detail')}")
                continue
            proposals.append(("job", resp))
        if not confirmed:
            recommended.setdefault(r["sectionTimerGroup"], []).append(r["jobCode"])
    print(f"+ job rates proposed: {sum(1 for k, _ in proposals if k == 'job')}, revised: {revised}")
    review.append("LWAGP001-026 section groups: confirmed by the business.")
    for g, codes in sorted(recommended.items()):
        review.append(f"Section group {g} (recommended, not yet confirmed): {', '.join(codes)}")
    if uncoded:
        review.append("NEW job codes created for blocks without codes (confirm the codes with HR): "
                      + "; ".join(f"{u['jobCode']} = {u['description']} [{u['costMode']}]" for u in uncoded))
    for p in problems:
        review.append(f"NOT imported: {p}")

    # Extra work
    bga, skipped = parse_extra_work(wb)
    for body in bga:
        code_q = urllib.parse.quote(body["taskCode"])
        _, current = maker.call("GET", f"/api/v1/rates/extra-work?code={code_q}")
        if any(c["effectiveFrom"] == args.effective_from and c.get("variant") == body.get("variant")
               and c["review"]["status"] != "REJECTED" for c in current):
            continue
        status, resp = maker.call("POST", "/api/v1/rates/extra-work",
                                  {k: v for k, v in dict(body, effectiveFrom=args.effective_from).items() if v is not None})
        if status != 201:
            print(f"extra work {body['taskCode']}: {status} {resp.get('detail')}")
            continue
        proposals.append(("extra-work", resp))
        review.append(f"{body['taskCode']}{' / ' + body['variant'] if body.get('variant') else ''}: "
                      f"{body['payType']}{' per ' + body['pieceUnit'] if body.get('pieceUnit') else ''}")
    print(f"+ extra work rates proposed: {sum(1 for k, _ in proposals if k == 'extra-work')}")

    # Optional local-demo approval by a DIFFERENT user (the API enforces 4-eyes regardless).
    if args.approve_as:
        checker = Api(args.approve_as)
        ok = 0
        for kind, rate in proposals:
            status, resp = checker.call("POST", f"/api/v1/rates/{kind}/{rate['id']}/approve",
                                        {"rowVersion": rate["review"]["rowVersion"], "note": "Seeded from wages.xlsx"})
            ok += status == 200
            if status != 200:
                print(f"approve {kind} {rate['id']}: {status} {resp.get('detail')}")
        print(f"+ approved {ok}/{len(proposals)} as {args.approve_as}")

    print("\n=== NEEDS HUMAN REVIEW ===")
    for line in review:
        print(" -", line)
    for line in skipped:
        print("  - NOT imported:", line)
    print("  - NOT imported: BGT transport rates (to be entered in Rates > Transport when available).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
