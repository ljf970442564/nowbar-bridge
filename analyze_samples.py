"""分析 notifications.jsonl 样本，评估当前 rules.json 的覆盖情况。

用法：python analyze_samples.py <samples.jsonl> <rules.json>
"""
import collections
import json
import sys


def load_rows(path):
    rows, bad = [], 0
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            try:
                rows.append(json.loads(line))
            except Exception:
                bad += 1
    return rows, bad


def main():
    path, rules_path = sys.argv[1], sys.argv[2]
    rules = json.load(open(rules_path, encoding="utf-8"))
    rows, bad = load_rows(path)

    print(f"样本总数 {len(rows)}  解析失败 {bad}")
    if not rows:
        return

    by_pkg = collections.Counter(r.get("pkg", "") for r in rows)
    print("\n== 通知最多的包 ==")
    for pkg, c in by_pkg.most_common(25):
        print(f"{c:7d}  {pkg}")

    ongoing = sum(1 for r in rows if r.get("ongoing"))
    print(f"\n== 常驻通知占比 == {ongoing} ({ongoing / len(rows) * 100:.1f}%)")

    fw = rules.get("forwardKeywords", [])
    sk = rules.get("skipKeywords", [])
    fp = set(rules.get("forwardPackages", []))
    sp = set(rules.get("skipPackages", []))

    hit_f, hit_s = collections.Counter(), collections.Counter()
    for r in rows:
        h = (str(r.get("title", "")) + " " + str(r.get("text", ""))).lower()
        for k in fw:
            if k.lower() in h:
                hit_f[k] += 1
        for k in sk:
            if k.lower() in h:
                hit_s[k] += 1

    print("\n== 转发关键词命中 ==")
    for k, c in hit_f.most_common(20):
        print(f"{c:7d}  {k}")
    print("\n== 跳过关键词命中 ==")
    for k, c in hit_s.most_common(20):
        print(f"{c:7d}  {k}")

    def decide(r):
        p = r.get("pkg", "")
        if p in sp:
            return "跳过包名"
        if p in fp:
            return "转发包名"
        h = (str(r.get("title", "")) + " " + str(r.get("text", ""))).lower()
        if any(k.lower() in h for k in sk):
            return "跳过关键词"
        if any(k.lower() in h for k in fw):
            return "转发关键词"
        return "未命中"

    dist = collections.Counter(decide(r) for r in rows)
    print("\n== 按当前规则会怎么判 ==")
    for k, c in dist.most_common():
        print(f"{c:7d}  {k}")

    print("\n== 各包样例（前 15 个包，各 2 条）==")
    for pkg, _ in by_pkg.most_common(15):
        ex = [r for r in rows if r.get("pkg") == pkg][:2]
        print(f"\n-- {pkg}  共 {by_pkg[pkg]} 条")
        for r in ex:
            print("   T:", str(r.get("title", ""))[:70])
            print("   X:", str(r.get("text", ""))[:90], "| ongoing=", r.get("ongoing"))


if __name__ == "__main__":
    main()
