#!/usr/bin/env bash
# Report-only: counts raw design literals outside ui/ds and ui/theme. Always exits 0.
cd "$(dirname "$0")/.." || exit 0
SRC=app/src/main/java
count() { grep -rEo --include='*.kt' "$1" "$SRC" 2>/dev/null | grep -Ev '/ui/(ds|theme)/' | wc -l; }
echo "ds-lint (report only, outside ui/ds and ui/theme):"
echo "  Color(0x...)              : $(count 'Color\(0x[0-9A-Fa-f]+\)')"
echo "  fontSize = N.sp           : $(count 'fontSize = [0-9.]+\.sp')"
echo "  RoundedCornerShape(N.dp)  : $(count 'RoundedCornerShape\([0-9.]+\.dp\)')"
exit 0
