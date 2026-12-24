import 'dart:io';
import 'package:tray_manager/tray_manager.dart';
import 'package:window_manager/window_manager.dart';
import 'app_controller.dart';

/// Cross-platform Desktop System Tray & Close-to-Tray manager (Windows Notification Area & macOS Menu Bar).
class TrayService with TrayListener, WindowListener {
  final AppController ctrl;
  bool _initialized = false;

  TrayService(this.ctrl);

  Future<void> init() async {
    if (_initialized) return;
    _initialized = true;
    try {
      windowManager.addListener(this);
      await windowManager.setPreventClose(true);
      ctrl.setWindowMaximized(await windowManager.isMaximized());
      ctrl.setWindowFullScreen(await windowManager.isFullScreen());
    } catch (_) {}

    try {
      trayManager.addListener(this);
      await trayManager.setIcon(
        Platform.isWindows ? 'assets/app_icon.ico' : 'assets/app_icon.png',
      );
      if (!Platform.isLinux) {
        await trayManager.setToolTip('i短剧 桌面版');
      }
      await _rebuildMenu();
    } catch (_) {}
  }

  Future<void> _rebuildMenu() async {
    try {
      final menu = Menu(
        items: [
          MenuItem(key: 'show', label: '显示 i短剧 主窗口'),
          MenuItem.separator(),
          MenuItem(key: 'toggle_play', label: '播放 / 暂停'),
          MenuItem(key: 'toggle_mini', label: '9:16 小窗 / 还原主窗'),
          MenuItem(key: 'boss_hide', label: '老板键静音隐藏'),
          MenuItem.separator(),
          MenuItem(key: 'quit', label: '彻底退出 i短剧'),
        ],
      );
      await trayManager.setContextMenu(menu);
    } catch (_) {}
  }

  @override
  void onTrayIconMouseDown() {
    if (Platform.isWindows) {
      ctrl.restoreFromTray();
    } else {
      trayManager.popUpContextMenu();
    }
  }

  @override
  void onTrayIconRightMouseDown() {
    trayManager.popUpContextMenu();
  }

  @override
  Future<void> onTrayMenuItemClick(MenuItem menuItem) async {
    switch (menuItem.key) {
      case 'show':
        await ctrl.restoreFromTray();
        break;
      case 'toggle_play':
        if (ctrl.hasActiveVideo) {
          await ctrl.videoPlayer.playOrPause();
        } else if (ctrl.currentTrack != null) {
          await ctrl.toggleMusicPlayPause();
        }
        break;
      case 'toggle_mini':
        await ctrl.restoreFromTray();
        if (ctrl.hasActiveVideo) {
          await ctrl.toggleMiniDramaWindow();
        }
        break;
      case 'boss_hide':
        await ctrl.videoPlayer.pause();
        await ctrl.musicPlayer.pause();
        await ctrl.hideToTray();
        break;
      case 'quit':
        await _forceExit();
        break;
    }
  }

  @override
  Future<void> onWindowClose() async {
    if (ctrl.settings.closeToTray) {
      await ctrl.hideToTray();
    } else {
      await _forceExit();
    }
  }

  @override
  void onWindowMaximize() {
    ctrl.setWindowMaximized(true);
  }

  @override
  void onWindowUnmaximize() {
    ctrl.setWindowMaximized(false);
  }

  @override
  void onWindowEnterFullScreen() {
    ctrl.setWindowFullScreen(true);
  }

  @override
  void onWindowLeaveFullScreen() {
    ctrl.setWindowFullScreen(false);
  }

  Future<void> _forceExit() async {
    await ctrl.quitApp();
  }

  void dispose() {
    if (!_initialized) return;
    trayManager.removeListener(this);
    windowManager.removeListener(this);
  }
}
