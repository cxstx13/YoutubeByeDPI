# Сборка патча

Linux, JDK 21, Kotlin из скрипта сборки, CMake 3.22–3.31, Ninja, Git, curl, unzip и Python 3.

Укажите в `ANDROID_HOME` путь к Android SDK с платформой 34, в `ANDROID_NDK_HOME` — путь к NDK r26d. Запустите `bash build-rlx.sh` из этой папки.

Основа — [RLX 2.6.0](https://github.com/Ramik4/rlx-patches/tree/v2.6.0) и [Morphe](https://github.com/MorpheApp/morphe-patches). Добавлены [ByeDPI](https://github.com/hufrea/byedpi) и [ShadowHook](https://github.com/bytedance/android-inline-hook) для ARM64 и ARMv7, профиль настроек и отключение уведомления об обновлении патчей.

[Лицензия](LICENSE) · [Уведомления](NOTICE) · [ByeDPI](ByeDPI-LICENSE.txt) · [ShadowHook](ShadowHook-LICENSE.txt)
