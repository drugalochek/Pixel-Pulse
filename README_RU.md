# Pixel Pulse 0.1.0 — стартовый Android-проект

Первый прототип содержит:
- Android-приложение на Kotlin + Jetpack Compose + Material 3;
- динамическую системную палитру Android 12+;
- экран управления разрешением;
- тестовый плавающий островок через TYPE_APPLICATION_OVERLAY;
- раскрытие и сворачивание по нажатию.

**Это ещё не финальный Dynamic Island.** Музыка, уведомления, батарея, таймер, звонки и навигация будут добавлены отдельными этапами.

## Требования

- Android Studio (стабильная версия)
- JDK 17
- Android SDK Platform 36
- Gradle 8.13
- Windows 10/11 для локальной сборки

## Сборка через GitHub Actions

Каждый push в main запускает workflow Android APK Build. APK прикрепляется к успешному запуску как Artifact.

Откройте репозиторий → Actions → Android APK Build → последний запуск → Artifacts → pixel-pulse-debug-apk.

## Локальная сборка

Откройте проект в Android Studio, дождитесь Gradle Sync и выполните:

```bat
gradle assembleDebug
```

Или используйте Build → Build APK(s).

APK: app/build/outputs/apk/debug/app-debug.apk

## Первый запуск

1. Установите APK на Pixel.
2. Откройте Pixel Pulse.
3. Разрешите отображение поверх других приложений.
4. Вернитесь в приложение и нажмите Show Pixel Pulse.
5. Нажмите капсулу для раскрытия; Hide Pixel Pulse останавливает островок.

## Текущие ограничения

- Островок пока демонстрационный, без системных событий.
- Положение и внешний вид пока фиксированные.
- Сервис пока не foreground service, поэтому Android может остановить его в фоне.
- Для полноценной версии нужны обработчики MediaSession, NotificationListenerService, BatteryManager, таймеров, звонков и разрешённые источники навигационных событий.
- Разрешение «поверх других приложений» выдаётся пользователем вручную.

## Технологии

- Android Gradle Plugin 8.13.2
- Gradle 8.13
- Kotlin 2.2.21
- Compile SDK 36
- Target SDK 35
- Min SDK 26
