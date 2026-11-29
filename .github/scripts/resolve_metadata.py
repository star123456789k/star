import re
import sys

path = "app/build.gradle.kts"
with open(path, "r", encoding="utf-8") as f:
    text = f.read()

pattern = re.compile(r"<<<<<<< .*?\n(.*?)=======\n(.*?)>>>>>>> .*?\n", re.S)
matches = list(pattern.finditer(text))
if not matches:
    sys.exit(0)

for m in matches:
    ours, theirs = m.group(1), m.group(2)
    lines = [line.strip() for line in (ours + "\n" + theirs).splitlines() if line.strip()]
    if not lines or not all(line.startswith("versionCode") or line.startswith("versionName") for line in lines):
        print("Non-version conflict in app/build.gradle.kts; aborting auto-resolve.", file=sys.stderr)
        sys.exit(1)

resolved = pattern.sub(lambda m: m.group(2), text)
with open(path, "w", encoding="utf-8") as f:
    f.write(resolved)

print("Resolved versionCode/versionName conflicts in app/build.gradle.kts.")
