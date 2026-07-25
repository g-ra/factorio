#!/usr/bin/env bash
# Подтягивает исходники llama.cpp в app/src/main/cpp/third_party/llama.cpp.
# Без них APK собирается, но пересказ работает только в экстрактивном режиме.
set -euo pipefail

# По умолчанию берём master: мост написан под актуальный C API llama.cpp.
# Чтобы зафиксировать версию, задайте тег явно: LLAMA_TAG=b1234 ./scripts/fetch_llama.sh
# Список функций API, которые использует мост, перечислен в шапке llama_bridge.cpp —
# если апстрим их переименует, правка займёт несколько строк.
LLAMA_TAG="${LLAMA_TAG:-master}"

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
target="$root/app/src/main/cpp/third_party/llama.cpp"

if [ -d "$target/.git" ]; then
    echo "llama.cpp уже на месте: $target"
    echo "Текущая версия: $(git -C "$target" describe --tags --always)"
    exit 0
fi

mkdir -p "$(dirname "$target")"
echo "Клонирую llama.cpp ($LLAMA_TAG) в $target ..."
git clone --depth 1 --branch "$LLAMA_TAG" https://github.com/ggml-org/llama.cpp.git "$target"

echo
echo "Готово. Дальше:"
echo "  1. Убедитесь, что в Android Studio установлены NDK и CMake"
echo "     (Settings -> SDK Manager -> SDK Tools)."
echo "  2. Пересоберите проект — CMake подхватит исходники автоматически."
