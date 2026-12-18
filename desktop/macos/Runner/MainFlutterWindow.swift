import AVFoundation
import Cocoa
import FlutterMacOS
import SwiftUI

class MainFlutterWindow: NSWindow {
  private var floatingChannel: FlutterMethodChannel?

  override func awakeFromNib() {
    ensureLoopbackNoProxy()
    let flutterViewController = FlutterViewController()
    let windowFrame = self.frame
    self.contentViewController = flutterViewController
    self.setFrame(windowFrame, display: true)

    RegisterGeneratedPlugins(registry: flutterViewController)

    // Register native independent floating video panel channel (true dual-window + game overlay!)
    let channel = FlutterMethodChannel(
      name: "app.iduanju/floating_player",
      binaryMessenger: flutterViewController.engine.binaryMessenger
    )
    self.floatingChannel = channel
    FloatingVideoPanelController.shared.attach(channel: channel, mainWindow: self)

    super.awakeFromNib()
  }
}

// MARK: - Non-Activating Floating NSPanel (Floats above Fullscreen Spaces & Games without stealing focus!)

final class FloatingVideoPanel: NSPanel {
  override var canBecomeKey: Bool { true }
  override var canBecomeMain: Bool { false }
}

// MARK: - Observable State for Native Floating Video Window

final class FloatingPlayerStore: ObservableObject {
  @Published var title: String = "正在播放"
  @Published var episodeTitle: String = ""
  @Published var episodeIndex: Int = 0
  @Published var episodeCount: Int = 0
  @Published var episodeNames: [String] = []
  @Published var isFavorited: Bool = false
  @Published var isPlaying: Bool = true
  @Published var isLoading: Bool = true
  @Published var isMuted: Bool = false
  @Published var rate: Double = 1.0
  @Published var currentSeconds: Double = 0
  @Published var durationSeconds: Double = 0
  @Published var chromeVisible: Bool = true
  @Published var gameSuperTop: Bool = true
  @Published var panelOpacity: Double = 1.0
  @Published var osdText: String? = nil
  @Published var hold2xActive: Bool = false
  @Published var activeSheet: FloatingSheet = .none
  @Published var epGroupIndex: Int = 0
  @Published var isVertical: Bool = true
  @Published var isLive: Bool = false

  enum FloatingSheet {
    case none
    case episodes
    case speeds
  }

  let player = AVPlayer()
  private var timeObserver: Any?
  private var statusObs: NSKeyValueObservation?
  private var rateObs: NSKeyValueObservation?
  private var endObs: NSObjectProtocol?
  private var hideTimer: Timer?
  private var osdTimer: Timer?
  private var savedRateBeforeHold: Double = 1.0
  private var pendingSeekMs: Int = 0
  private var lastReportedSec: Int = -10

  var onRequestEpisode: ((Int) -> Void)?
  var onToggleFavorite: (() -> Void)?
  var onRestoreToMain: ((Int, Bool, Double) -> Void)?
  var onClosePanel: ((Int) -> Void)?
  var onProgressTick: ((Int, Int) -> Void)?
  var onPlaybackError: ((String) -> Void)?
  var onApplyWindowStyle: ((Bool, Double) -> Void)?

  init() {
    player.actionAtItemEnd = .none
    rateObs = player.observe(\.timeControlStatus, options: [.new]) { [weak self] p, _ in
      DispatchQueue.main.async {
        guard let self = self else { return }
        self.isPlaying = (p.timeControlStatus == .playing)
        self.isLoading = (p.timeControlStatus == .waitingToPlayAtSpecifiedRate)
      }
    }
    let interval = CMTime(seconds: 0.25, preferredTimescale: 600)
    timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] cmTime in
      guard let self = self else { return }
      let sec = cmTime.seconds
      if sec.isFinite && sec >= 0 {
        self.currentSeconds = sec
      }
      if let dur = self.player.currentItem?.duration.seconds, dur.isFinite && dur > 0 {
        self.durationSeconds = dur
      }
      let whole = Int(self.currentSeconds)
      if whole > 0 && abs(whole - self.lastReportedSec) >= 5 {
        self.lastReportedSec = whole
        self.onProgressTick?(Int(self.currentSeconds * 1000), Int(self.durationSeconds * 1000))
      }
    }
  }

  deinit {
    cleanup()
  }

  func cleanup() {
    hideTimer?.invalidate()
    hideTimer = nil
    osdTimer?.invalidate()
    osdTimer = nil
    if let obs = timeObserver {
      player.removeTimeObserver(obs)
      timeObserver = nil
    }
    statusObs?.invalidate()
    statusObs = nil
    rateObs?.invalidate()
    rateObs = nil
    if let eo = endObs {
      NotificationCenter.default.removeObserver(eo)
      endObs = nil
    }
    player.pause()
    player.replaceCurrentItem(with: nil)
  }

  func loadStream(
    urlString: String,
    headers: [String: String],
    title: String?,
    episodeTitle: String,
    episodeIndex: Int,
    episodeCount: Int,
    episodeNames: [String]?,
    isFavorited: Bool?,
    positionMs: Int,
    rate: Double,
    volume: Double?,
    isVertical: Bool?,
    isLive: Bool = false
  ) {
    if let t = title { self.title = t }
    self.episodeTitle = episodeTitle
    self.episodeIndex = episodeIndex
    self.episodeCount = episodeCount
    if let names = episodeNames { self.episodeNames = names }
    if let fav = isFavorited { self.isFavorited = fav }
    if let vert = isVertical { self.isVertical = vert }
    self.isLive = isLive
    if isLive && self.activeSheet == .speeds { self.activeSheet = .none }
    self.epGroupIndex = max(0, episodeIndex / 30)
    self.rate = isLive ? 1.0 : rate
    self.pendingSeekMs = isLive ? 0 : max(0, positionMs)
    self.currentSeconds = isLive ? 0 : Double(positionMs) / 1000.0
    self.durationSeconds = 0
    self.isLoading = true
    self.lastReportedSec = -10
    if let v = volume {
      let clamped = Float(max(0.0, min(1.0, v / 100.0)))
      self.player.volume = clamped
      self.isMuted = clamped <= 0.01
    }

    guard let url = URL(string: urlString) else {
      self.onPlaybackError?("无效视频地址")
      return
    }

    statusObs?.invalidate()
    if let eo = endObs {
      NotificationCenter.default.removeObserver(eo)
      endObs = nil
    }

    var options: [String: Any] = [:]
    if !headers.isEmpty {
      options["AVURLAssetHTTPHeaderFieldsKey"] = headers
    }
    let asset = AVURLAsset(url: url, options: options.isEmpty ? nil : options)
    let item = AVPlayerItem(asset: asset)

    statusObs = item.observe(\.status, options: [.new]) { [weak self] observed, _ in
      DispatchQueue.main.async {
        guard let self = self else { return }
        switch observed.status {
        case .readyToPlay:
          self.isLoading = false
          if let dur = observed.duration.seconds.isFinite ? observed.duration.seconds : nil, dur > 0 {
            self.durationSeconds = dur
          }
          if self.pendingSeekMs > 800 {
            let seekTime = CMTime(value: Int64(self.pendingSeekMs), timescale: 1000)
            self.pendingSeekMs = 0
            self.player.seek(to: seekTime, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
              guard let self = self else { return }
              self.player.playImmediately(atRate: Float(self.rate))
            }
          } else {
            self.pendingSeekMs = 0
            self.player.playImmediately(atRate: Float(self.rate))
          }
        case .failed:
          self.isLoading = false
          let msg = observed.error?.localizedDescription ?? "独立悬浮窗解码失败"
          self.onPlaybackError?(msg)
        default:
          break
        }
      }
    }

    endObs = NotificationCenter.default.addObserver(
      forName: .AVPlayerItemDidPlayToEndTime,
      object: item,
      queue: .main
    ) { [weak self] _ in
      guard let self = self else { return }
      if self.episodeIndex + 1 < self.episodeCount {
        self.selectEpisode(self.episodeIndex + 1)
      }
    }

    player.replaceCurrentItem(with: item)
    player.playImmediately(atRate: Float(self.rate))
    flashChrome()
  }

  func togglePlayPause() {
    if player.timeControlStatus == .playing {
      player.pause()
      isPlaying = false
      showOsd("已暂停")
    } else {
      player.playImmediately(atRate: Float(rate))
      isPlaying = true
      showOsd("继续播放")
    }
    flashChrome()
  }

  func seek(toSeconds sec: Double) {
    guard !isLive else { return }
    let clamped = max(0, durationSeconds > 0 ? min(sec, durationSeconds) : sec)
    currentSeconds = clamped
    let t = CMTime(seconds: clamped, preferredTimescale: 600)
    player.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
    flashChrome()
  }

  func seekRelative(_ delta: Double) {
    guard !isLive else { return }
    seek(toSeconds: currentSeconds + delta)
    showOsd(delta > 0 ? "快进 \(Int(delta))s" : "快退 \(Int(-delta))s")
  }

  func setPlaybackRate(_ newRate: Double) {
    guard !isLive else { return }
    rate = newRate
    if isPlaying {
      player.rate = Float(newRate)
    }
    showOsd("倍速 \(formatRate(newRate))")
    flashChrome()
  }

  func toggleMute() {
    isMuted.toggle()
    player.isMuted = isMuted
    showOsd(isMuted ? "已静音" : "声音已恢复")
    flashChrome()
  }

  func toggleGameSuperTop() {
    gameSuperTop.toggle()
    onApplyWindowStyle?(gameSuperTop, panelOpacity)
    showOsd(gameSuperTop ? "游戏超置顶：开" : "普通悬浮置顶")
    flashChrome()
  }

  func cycleOpacity() {
    if panelOpacity > 0.9 {
      panelOpacity = 0.78
    } else if panelOpacity > 0.68 {
      panelOpacity = 0.55
    } else {
      panelOpacity = 1.0
    }
    onApplyWindowStyle?(gameSuperTop, panelOpacity)
    showOsd("透明度 \(Int(round(panelOpacity * 100)))%")
    flashChrome()
  }

  func startHold2x() {
    guard !isLive, !hold2xActive else { return }
    savedRateBeforeHold = rate
    hold2xActive = true
    player.rate = 2.0
  }

  func endHold2x() {
    guard hold2xActive else { return }
    hold2xActive = false
    if isPlaying {
      player.rate = Float(savedRateBeforeHold)
    }
  }

  func stepEpisode(_ delta: Int) {
    guard episodeCount > 0 else { return }
    let next = episodeIndex + delta
    if next < 0 {
      showOsd("已经是第 1 集")
      return
    }
    if next >= episodeCount {
      showOsd("已经是最后一集")
      return
    }
    selectEpisode(next)
  }

  func selectEpisode(_ idx: Int) {
    guard idx >= 0 && idx < episodeCount else { return }
    activeSheet = .none
    isLoading = true
    let label = idx < episodeNames.count ? episodeNames[idx] : "第 \(idx + 1) 集"
    showOsd("切换至 \(label)")
    onRequestEpisode?(idx)
    flashChrome()
  }

  func flashChrome() {
    if !chromeVisible {
      chromeVisible = true
    }
    rearmHideTimer()
  }

  func toggleChrome() {
    if activeSheet != .none {
      activeSheet = .none
      rearmHideTimer()
      return
    }
    chromeVisible.toggle()
    if chromeVisible {
      rearmHideTimer()
    }
  }

  func rearmHideTimer() {
    hideTimer?.invalidate()
    hideTimer = Timer.scheduledTimer(withTimeInterval: 3.2, repeats: false) { [weak self] _ in
      DispatchQueue.main.async {
        guard let self = self else { return }
        if self.isPlaying && self.activeSheet == .none && !self.hold2xActive {
          self.chromeVisible = false
        }
      }
    }
  }

  func showOsd(_ text: String) {
    osdTimer?.invalidate()
    osdText = text
    osdTimer = Timer.scheduledTimer(withTimeInterval: 1.2, repeats: false) { [weak self] _ in
      DispatchQueue.main.async {
        self?.osdText = nil
      }
    }
  }

  func formatRate(_ r: Double) -> String {
    r.truncatingRemainder(dividingBy: 1) == 0 ? "\(Int(r))×" : String(format: "%.2g×", r)
  }

  func formatTime(_ sec: Double) -> String {
    guard sec.isFinite && sec > 0 else { return "00:00" }
    let total = Int(sec)
    let h = total / 3600
    let m = (total % 3600) / 60
    let s = total % 60
    if h > 0 {
      return String(format: "%d:%02d:%02d", h, m, s)
    }
    return String(format: "%02d:%02d", m, s)
  }
}

// MARK: - Native AVPlayerLayer NSView with ActiveAlways Hover + Mouse-Wheel Episode Switch

final class FloatingPlayerLayerNSView: NSView {
  let playerLayer = AVPlayerLayer()
  var onHoverActivity: (() -> Void)?
  var onWheelStep: ((Int) -> Void)?
  var onSingleTap: (() -> Void)?
  var onDoubleTap: (() -> Void)?
  var onHold2xStart: (() -> Void)?
  var onHold2xEnd: (() -> Void)?

  private var lastWheelAt: TimeInterval = 0
  private var trackingAreaRef: NSTrackingArea?
  private var dragStartMouse: NSPoint?
  private var dragStartOrigin: NSPoint?
  private var didDrag: Bool = false
  private var didHold2x: Bool = false
  private var holdWorkItem: DispatchWorkItem?
  private var singleTapWorkItem: DispatchWorkItem?

  override var acceptsFirstResponder: Bool { true }
  override var mouseDownCanMoveWindow: Bool { false }
  override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }

  override init(frame frameRect: NSRect) {
    super.init(frame: frameRect)
    wantsLayer = true
    layer?.backgroundColor = NSColor.black.cgColor
    playerLayer.videoGravity = .resizeAspect
    layer?.addSublayer(playerLayer)
  }

  required init?(coder: NSCoder) {
    fatalError("init(coder:) has not been implemented")
  }

  deinit {
    holdWorkItem?.cancel()
    singleTapWorkItem?.cancel()
  }

  override func layout() {
    super.layout()
    CATransaction.begin()
    CATransaction.setDisableActions(true)
    playerLayer.frame = bounds
    CATransaction.commit()
  }

  override func updateTrackingAreas() {
    super.updateTrackingAreas()
    if let existing = trackingAreaRef {
      removeTrackingArea(existing)
    }
    let area = NSTrackingArea(
      rect: bounds,
      options: [.mouseEnteredAndExited, .mouseMoved, .activeAlways, .inVisibleRect],
      owner: self,
      userInfo: nil
    )
    addTrackingArea(area)
    trackingAreaRef = area
  }

  override func mouseEntered(with event: NSEvent) {
    onHoverActivity?()
  }

  override func mouseMoved(with event: NSEvent) {
    onHoverActivity?()
  }

  override func mouseDown(with event: NSEvent) {
    onHoverActivity?()
    holdWorkItem?.cancel()
    didDrag = false
    didHold2x = false
    dragStartMouse = NSEvent.mouseLocation
    dragStartOrigin = window?.frame.origin

    if event.clickCount >= 2 {
      singleTapWorkItem?.cancel()
      singleTapWorkItem = nil
      onDoubleTap?()
      return
    }

    let hold = DispatchWorkItem { [weak self] in
      guard let self = self, !self.didDrag else { return }
      self.didHold2x = true
      self.onHold2xStart?()
    }
    holdWorkItem = hold
    DispatchQueue.main.asyncAfter(deadline: .now() + 0.36, execute: hold)
  }

  override func mouseDragged(with event: NSEvent) {
    guard !didHold2x,
          let startMouse = dragStartMouse,
          let startOrigin = dragStartOrigin,
          let win = window else { return }
    let cur = NSEvent.mouseLocation
    let dx = cur.x - startMouse.x
    let dy = cur.y - startMouse.y
    if !didDrag && hypot(dx, dy) < 4.0 {
      return
    }
    if !didDrag {
      didDrag = true
      holdWorkItem?.cancel()
      holdWorkItem = nil
      singleTapWorkItem?.cancel()
      singleTapWorkItem = nil
    }
    win.setFrameOrigin(NSPoint(x: startOrigin.x + dx, y: startOrigin.y + dy))
  }

  override func mouseUp(with event: NSEvent) {
    holdWorkItem?.cancel()
    holdWorkItem = nil
    dragStartMouse = nil
    dragStartOrigin = nil

    if didHold2x {
      didHold2x = false
      onHold2xEnd?()
      return
    }
    if didDrag {
      didDrag = false
      return
    }
    if event.clickCount == 1 {
      singleTapWorkItem?.cancel()
      let tap = DispatchWorkItem { [weak self] in
        self?.onSingleTap?()
      }
      singleTapWorkItem = tap
      DispatchQueue.main.asyncAfter(deadline: .now() + 0.21, execute: tap)
    }
  }

  override func scrollWheel(with event: NSEvent) {
    guard event.momentumPhase.isEmpty else { return }
    let now = Date().timeIntervalSince1970
    guard now - lastWheelAt > 0.65 else { return }
    let dy = event.scrollingDeltaY
    if dy < -18 {
      lastWheelAt = now
      onWheelStep?(1)
    } else if dy > 18 {
      lastWheelAt = now
      onWheelStep?(-1)
    }
  }
}

struct FloatingAVPlayerRepresentable: NSViewRepresentable {
  let player: AVPlayer
  let onHoverActivity: () -> Void
  let onWheelStep: (Int) -> Void
  let onSingleTap: () -> Void
  let onDoubleTap: () -> Void
  let onHold2xStart: () -> Void
  let onHold2xEnd: () -> Void

  func makeNSView(context: Context) -> FloatingPlayerLayerNSView {
    let view = FloatingPlayerLayerNSView()
    view.playerLayer.player = player
    view.onHoverActivity = onHoverActivity
    view.onWheelStep = onWheelStep
    view.onSingleTap = onSingleTap
    view.onDoubleTap = onDoubleTap
    view.onHold2xStart = onHold2xStart
    view.onHold2xEnd = onHold2xEnd
    return view
  }

  func updateNSView(_ nsView: FloatingPlayerLayerNSView, context: Context) {
    if nsView.playerLayer.player !== player {
      nsView.playerLayer.player = player
    }
    nsView.onHoverActivity = onHoverActivity
    nsView.onWheelStep = onWheelStep
    nsView.onSingleTap = onSingleTap
    nsView.onDoubleTap = onDoubleTap
    nsView.onHold2xStart = onHold2xStart
    nsView.onHold2xEnd = onHold2xEnd
  }
}

// MARK: - 1:1 Mobile-Style Obsidian Doodle SwiftUI HUD for Independent Floating Panel

// 悬浮 HUD 用到 Image(systemName:)、LazyVGrid/GridItem、.help(_:)、animation(_:value:) 等 macOS 11+
// API，10.15 目标下必须整段标注可用性，调用点用 #available 保护。
@available(macOS 11.0, *)
struct FloatingPlayerOverlayView: View {
  @ObservedObject var store: FloatingPlayerStore
  @State private var scrubbing: Bool = false
  @State private var scrubFraction: Double = 0

  private let accent = Color(red: 0.784, green: 0.961, blue: 0.259)   // #C8F542 Acid Lime
  private let heartPink = Color(red: 1.0, green: 0.373, blue: 0.659) // #FF5FA8 Heart Pink
  private let speeds: [Double] = [0.75, 1.0, 1.25, 1.5, 2.0, 3.0]

  private var showChrome: Bool {
    store.chromeVisible || store.activeSheet != .none || !store.isPlaying
  }

  var body: some View {
    ZStack {
      Color.black

      // 1) Hardware-decoded AVPlayer + Native AppKit drag-to-move, tap, double-tap, hold-2x & wheel switcher
      FloatingAVPlayerRepresentable(
        player: store.player,
        onHoverActivity: { store.flashChrome() },
        onWheelStep: { delta in
          if store.activeSheet == .none {
            store.stepEpisode(delta)
          }
        },
        onSingleTap: { store.toggleChrome() },
        onDoubleTap: { store.togglePlayPause() },
        onHold2xStart: { store.startHold2x() },
        onHold2xEnd: { store.endHold2x() }
      )

      // 2) Top Bar (Zero traffic light overlap + Drag pill + Favorite / Mute / Game Super-Top / Opacity)
      VStack(spacing: 0) {
        topBar
          .opacity(showChrome ? 1 : 0)
          .allowsHitTesting(showChrome)
          .animation(.easeOut(duration: 0.18), value: showChrome)

        if store.hold2xActive || store.osdText != nil {
          Text(store.hold2xActive ? "2.0× 倍速播放中" : (store.osdText ?? ""))
            .font(.system(size: 12, weight: .bold))
            .foregroundColor(accent)
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
            .background(Color.black.opacity(0.75))
            .overlay(Capsule().stroke(accent.opacity(0.45), lineWidth: 1))
            .clipShape(Capsule())
            .padding(.top, 6)
        }

        Spacer()

        // 3) Bottom Mobile Portrait Controls Stack
        if store.activeSheet == .none {
          bottomControls
            .opacity(showChrome ? 1 : 0)
            .allowsHitTesting(showChrome)
            .animation(.easeOut(duration: 0.18), value: showChrome)
        }
      }

      // 4) Center Mobile Controls (`⟲10 · ▶/⏸ · ⟳10`)
      if store.activeSheet == .none && !store.isLoading {
        HStack(spacing: 22) {
          if !store.isLive {
            circleBtn(systemName: "gobackward.10", size: 40, iconSize: 17) {
              store.seekRelative(-10)
            }
          }
          circleBtn(systemName: store.isPlaying ? "pause.fill" : "play.fill", size: 54, iconSize: 22) {
            store.togglePlayPause()
          }
          if !store.isLive {
            circleBtn(systemName: "goforward.10", size: 40, iconSize: 17) {
              store.seekRelative(10)
            }
          }
        }
        .opacity(showChrome ? 1 : 0)
        .allowsHitTesting(showChrome)
        .animation(.easeOut(duration: 0.18), value: showChrome)
      }

      if store.isLoading {
        HStack(spacing: 8) {
          Circle().fill(accent).frame(width: 7, height: 7)
          Text("缓冲中…")
            .font(.system(size: 12, weight: .bold))
            .foregroundColor(.white.opacity(0.92))
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(Color.black.opacity(0.75))
        .overlay(Capsule().stroke(accent.opacity(0.45), lineWidth: 1))
        .clipShape(Capsule())
      }

      // 5) Slide-Up Grouped Episode Picker / Speed Picker inside Floating Panel
      if store.activeSheet != .none {
        VStack {
          Spacer()
          bottomSheet
        }
        .transition(.move(edge: .bottom).combined(with: .opacity))
      }
    }
    .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: 18, style: .continuous)
        .stroke(store.gameSuperTop ? accent.opacity(0.32) : Color.white.opacity(0.16), lineWidth: 1)
    )
  }

  private var topBar: some View {
    ZStack {
      // Dead-center drag pill (pass hits through so dragging pill moves panel smoothly)
      Capsule()
        .fill(Color.white.opacity(0.30))
        .frame(width: 34, height: 4)
        .allowsHitTesting(false)

      HStack(spacing: 6) {
        circleBtn(systemName: "xmark", size: 30, iconSize: 12, help: "关闭悬浮窗") {
          store.onClosePanel?(Int(store.currentSeconds * 1000))
        }

        Spacer()

        // Mobile PlayerIconCluster: Favorite + Mute + Game Super-Top + Opacity
        HStack(spacing: 2) {
          clusterIcon(
            store.isFavorited ? "heart.fill" : "heart",
            color: store.isFavorited ? heartPink : .white,
            help: store.isFavorited ? "取消收藏" : "收藏"
          ) {
            store.onToggleFavorite?()
          }
          clusterIcon(
            store.isMuted ? "speaker.slash.fill" : "speaker.wave.2.fill",
            color: store.isMuted ? accent : .white,
            help: store.isMuted ? "取消静音" : "静音"
          ) {
            store.toggleMute()
          }
          clusterIcon(
            "gamecontroller.fill",
            color: store.gameSuperTop ? accent : .white.opacity(0.75),
            help: store.gameSuperTop ? "游戏超置顶已开（悬浮于全屏/游戏之上）" : "切换游戏超置顶"
          ) {
            store.toggleGameSuperTop()
          }
          clusterIcon(
            "circle.lefthalf.filled",
            color: store.panelOpacity < 0.95 ? accent : .white.opacity(0.85),
            help: "切换窗口透明度（100% / 78% / 55%）"
          ) {
            store.cycleOpacity()
          }
        }
        .padding(.horizontal, 5)
        .padding(.vertical, 3)
        .background(Color.black.opacity(0.50))
        .overlay(Capsule().stroke(Color.white.opacity(0.16), lineWidth: 0.8))
        .clipShape(Capsule())
      }
    }
    .padding(.horizontal, 12)
    .padding(.top, 12)
    .padding(.bottom, 16)
    .background(
      LinearGradient(
        colors: [Color.black.opacity(0.82), Color.clear],
        startPoint: .top,
        endPoint: .bottom
      )
      .allowsHitTesting(false)
    )
  }

  private var bottomControls: some View {
    let epNum = store.episodeIndex + 1
    let hasPrev = store.episodeIndex > 0
    let hasNext = store.episodeIndex + 1 < store.episodeCount
    let epBadge = store.episodeCount > 1 ? "第 \(epNum)/\(store.episodeCount) 集" : "选集"
    let liveFrac = store.durationSeconds > 0 ? min(1, max(0, store.currentSeconds / store.durationSeconds)) : 0
    let shownFrac = scrubbing ? scrubFraction : liveFrac
    let shownSec = scrubbing ? (scrubFraction * store.durationSeconds) : store.currentSeconds

    return VStack(alignment: .leading, spacing: 8) {
      HStack(alignment: .bottom, spacing: 8) {
        VStack(alignment: .leading, spacing: 2) {
          Text(store.title)
            .font(.system(size: 15, weight: .heavy))
            .foregroundColor(.white)
            .lineLimit(1)
            .shadow(color: .black.opacity(0.8), radius: 4)
          Text(store.episodeCount > 0 ? "\(store.episodeTitle.isEmpty ? "第\(epNum)集" : store.episodeTitle) · 共\(store.episodeCount)集" : "独立置顶悬浮窗")
            .font(.system(size: 11))
            .foregroundColor(.white.opacity(0.72))
            .lineLimit(1)
        }
        Spacer(minLength: 4)
        if hasPrev || hasNext {
          HStack(spacing: 6) {
            circleBtn(systemName: "chevron.up", size: 28, iconSize: 12, dimmed: !hasPrev, help: "上一集") {
              if hasPrev { store.stepEpisode(-1) }
            }
            circleBtn(systemName: "chevron.down", size: 28, iconSize: 12, dimmed: !hasNext, help: "下一集") {
              if hasNext { store.stepEpisode(1) }
            }
          }
        }
      }

      // Interactive Scrub Bar + Live Timestamps
      if !store.isLive {
        VStack(spacing: 4) {
          GeometryReader { geo in
            let w = max(1, geo.size.width)
            ZStack(alignment: .leading) {
              Capsule()
                .fill(Color.white.opacity(0.24))
                .frame(height: scrubbing ? 5 : 3.5)
              Capsule()
                .fill(accent)
                .frame(width: w * CGFloat(shownFrac), height: scrubbing ? 5 : 3.5)
              Circle()
                .fill(Color.white)
                .frame(width: scrubbing ? 13 : 10, height: scrubbing ? 13 : 10)
                .offset(x: max(0, min(w - (scrubbing ? 13 : 10), w * CGFloat(shownFrac) - (scrubbing ? 6.5 : 5))))
            }
            .frame(height: 18)
            .contentShape(Rectangle())
            .gesture(
              DragGesture(minimumDistance: 0)
                .onChanged { val in
                  scrubbing = true
                  scrubFraction = min(1, max(0, Double(val.location.x / w)))
                  store.flashChrome()
                }
                .onEnded { val in
                  let f = min(1, max(0, Double(val.location.x / w)))
                  scrubbing = false
                  if store.durationSeconds > 0 {
                    store.seek(toSeconds: f * store.durationSeconds)
                  }
                }
            )
          }
          .frame(height: 18)

          HStack {
            Text(store.formatTime(shownSec))
              .font(.system(size: 10.5, design: .monospaced))
              .foregroundColor(.white.opacity(0.75))
            Spacer()
            Text(store.formatTime(store.durationSeconds))
              .font(.system(size: 10.5, design: .monospaced))
              .foregroundColor(.white.opacity(0.55))
          }
        }
      }

      // 1:1 Mobile `PlayerPortraitDock`: Play/Pause · Episodes Capsule | Speed · Restore to Main Window
      HStack(spacing: 6) {
        circleBtn(systemName: store.isPlaying ? "pause.fill" : "play.fill", size: 34, iconSize: 14) {
          store.togglePlayPause()
        }

        if store.episodeCount > 1 {
          Button(action: {
            store.epGroupIndex = max(0, store.episodeIndex / 30)
            store.activeSheet = .episodes
          }) {
            HStack(spacing: 5) {
              Image(systemName: "square.grid.2x2")
                .font(.system(size: 11.5, weight: .semibold))
              Text(epBadge)
                .font(.system(size: 11.5, weight: .bold))
                .lineLimit(1)
            }
            .foregroundColor(.white)
            .padding(.horizontal, 10)
            .frame(height: 32)
            .background(Color.black.opacity(0.48))
            .overlay(Capsule().stroke(Color.white.opacity(0.18), lineWidth: 0.8))
            .clipShape(Capsule())
          }
          .buttonStyle(.plain)
        }

        Spacer(minLength: 4)

        if !store.isLive {
          Button(action: { store.activeSheet = .speeds }) {
            Text(store.formatRate(store.rate))
              .font(.system(size: 11.5, weight: .bold, design: .monospaced))
              .foregroundColor(abs(store.rate - 1.0) > 0.01 ? accent : .white)
              .padding(.horizontal, 10)
              .frame(height: 32)
              .background(abs(store.rate - 1.0) > 0.01 ? accent.opacity(0.20) : Color.black.opacity(0.48))
              .overlay(Capsule().stroke(abs(store.rate - 1.0) > 0.01 ? accent.opacity(0.55) : Color.white.opacity(0.18), lineWidth: 0.8))
              .clipShape(Capsule())
          }
          .buttonStyle(.plain)
        }

        circleBtn(
          systemName: "arrow.up.left.and.arrow.down.right",
          size: 32,
          iconSize: 12.5,
          accented: true,
          help: "回到主窗口继续播放"
        ) {
          store.onRestoreToMain?(Int(store.currentSeconds * 1000), store.isPlaying, store.rate)
        }
      }
    }
    .padding(.horizontal, 14)
    .padding(.top, 28)
    .padding(.bottom, 14)
    .background(
      LinearGradient(
        colors: [Color.clear, Color.black.opacity(0.90)],
        startPoint: .top,
        endPoint: .bottom
      )
    )
  }

  private var bottomSheet: some View {
    let groupCount = max(1, (store.episodeCount + 29) / 30)
    let safeGroup = min(max(0, store.epGroupIndex), groupCount - 1)
    let startIdx = safeGroup * 30
    let endIdx = min(store.episodeCount, startIdx + 30)

    return VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text(store.activeSheet == .episodes ? "选集 · 共 \(store.episodeCount) 集" : "播放倍速")
          .font(.system(size: 14, weight: .heavy))
          .foregroundColor(.white)
        Spacer()
        Button(action: { store.activeSheet = .none }) {
          Image(systemName: "xmark")
            .font(.system(size: 12, weight: .bold))
            .foregroundColor(.white.opacity(0.75))
            .frame(width: 26, height: 26)
        }
        .buttonStyle(.plain)
      }

      if store.activeSheet == .episodes {
        if groupCount > 1 {
          ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
              ForEach(0..<groupCount, id: \.self) { g in
                let lo = g * 30 + 1
                let hi = min(store.episodeCount, (g + 1) * 30)
                let on = g == safeGroup
                Button(action: { store.epGroupIndex = g }) {
                  Text("\(lo)-\(hi)")
                    .font(.system(size: 11.5, weight: on ? .bold : .medium, design: .monospaced))
                    .foregroundColor(on ? accent : .white.opacity(0.75))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(on ? Color.white.opacity(0.16) : Color.white.opacity(0.06))
                    .clipShape(Capsule())
                }
                .buttonStyle(.plain)
              }
            }
          }
        }

        ScrollView {
          LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 7), count: 5), spacing: 7) {
            ForEach(startIdx..<endIdx, id: \.self) { idx in
              let on = idx == store.episodeIndex
              Button(action: { store.selectEpisode(idx) }) {
                Text("\(idx + 1)")
                  .font(.system(size: 12.5, weight: on ? .heavy : .medium, design: .monospaced))
                  .foregroundColor(on ? accent : .white)
                  .frame(maxWidth: .infinity)
                  .frame(height: 34)
                  .background(on ? accent.opacity(0.22) : Color.white.opacity(0.08))
                  .overlay(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                      .stroke(on ? accent : Color.clear, lineWidth: 1)
                  )
                  .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
              }
              .buttonStyle(.plain)
            }
          }
        }
        .frame(maxHeight: 240)
      } else {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
          ForEach(speeds, id: \.self) { sp in
            let on = abs(store.rate - sp) < 0.01
            Button(action: {
              store.setPlaybackRate(sp)
              store.activeSheet = .none
            }) {
              Text(store.formatRate(sp))
                .font(.system(size: 13, weight: on ? .heavy : .semibold, design: .monospaced))
                .foregroundColor(on ? accent : .white)
                .frame(maxWidth: .infinity)
                .frame(height: 36)
                .background(on ? accent.opacity(0.22) : Color.white.opacity(0.08))
                .overlay(
                  RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .stroke(on ? accent : Color.clear, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
            .buttonStyle(.plain)
          }
        }
      }
    }
    .padding(14)
    .background(Color(red: 0.063, green: 0.063, blue: 0.078).opacity(0.95))
    .overlay(
      RoundedRectangle(cornerRadius: 18, style: .continuous)
        .stroke(Color.white.opacity(0.14), lineWidth: 0.8)
    )
    .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
  }

  private func circleBtn(
    systemName: String,
    size: CGFloat,
    iconSize: CGFloat,
    accented: Bool = false,
    dimmed: Bool = false,
    help: String = "",
    action: @escaping () -> Void
  ) -> some View {
    Button(action: action) {
      Image(systemName: systemName)
        .font(.system(size: iconSize, weight: .semibold))
        .foregroundColor(accented ? accent : (dimmed ? .white.opacity(0.32) : .white))
        .frame(width: size, height: size)
        .background(accented ? accent.opacity(0.20) : Color.black.opacity(0.48))
        .overlay(
          Circle().stroke(accented ? accent.opacity(0.55) : Color.white.opacity(0.18), lineWidth: 0.8)
        )
        .clipShape(Circle())
    }
    .buttonStyle(.plain)
    .help(help)
  }

  private func clusterIcon(_ systemName: String, color: Color, help: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Image(systemName: systemName)
        .font(.system(size: 13, weight: .semibold))
        .foregroundColor(color)
        .frame(width: 28, height: 26)
    }
    .buttonStyle(.plain)
    .help(help)
  }
}

// MARK: - Native Floating Window Singleton Controller

final class FloatingVideoPanelController {
  static let shared = FloatingVideoPanelController()

  private weak var channel: FlutterMethodChannel?
  private weak var mainWindow: NSWindow?
  private var panel: FloatingVideoPanel?
  private var store: FloatingPlayerStore?

  func attach(channel: FlutterMethodChannel, mainWindow: NSWindow) {
    self.channel = channel
    self.mainWindow = mainWindow
    channel.setMethodCallHandler { [weak self] call, result in
      guard let self = self else {
        result(nil)
        return
      }
      switch call.method {
      case "open":
        guard let args = call.arguments as? [String: Any],
              let url = args["url"] as? String else {
          result(FlutterError(code: "INVALID_ARGS", message: "missing url", details: nil))
          return
        }
        if #available(macOS 11.0, *) {
          self.openPanel(args: args, url: url)
          result(true)
        } else {
          // macOS 10.15 无 SwiftUI 悬浮 HUD：返回错误让 Dart 侧 catch 回退到主窗小窗播放。
          result(FlutterError(
            code: "MACOS_10_15_UNSUPPORTED",
            message: "独立悬浮窗需要 macOS 11 及以上，已回退为主窗口小窗播放",
            details: nil
          ))
        }
      case "loadEpisode":
        guard let args = call.arguments as? [String: Any],
              let url = args["url"] as? String else {
          result(false)
          return
        }
        self.loadEpisode(args: args, url: url)
        result(true)
      case "updateFavorite":
        if let args = call.arguments as? [String: Any],
           let fav = args["isFavorited"] as? Bool {
          DispatchQueue.main.async {
            self.store?.isFavorited = fav
          }
        }
        result(true)
      case "restore":
        DispatchQueue.main.async { [weak self] in
          guard let self = self, let store = self.store else { return }
          let posMs = Int(store.currentSeconds * 1000)
          let playing = store.isPlaying
          let rate = store.rate
          self.closePanel(notifyFlutter: false)
          self.mainWindow?.makeKeyAndOrderFront(nil)
          NSApp.activate(ignoringOtherApps: true)
          self.channel?.invokeMethod("onRestoreToMain", arguments: [
            "positionMs": posMs,
            "playing": playing,
            "rate": rate,
          ])
        }
        result(true)
      case "close":
        self.closePanel(notifyFlutter: false)
        result(true)
      default:
        result(FlutterMethodNotImplemented)
      }
    }
  }

  @available(macOS 11.0, *)
  private func openPanel(args: [String: Any], url: String) {
    DispatchQueue.main.async { [weak self] in
      guard let self = self else { return }
      let isVertical = (args["isVertical"] as? Bool) ?? true
      let targetSize = isVertical ? NSSize(width: 360, height: 640) : NSSize(width: 560, height: 315)
      let minSize = isVertical ? NSSize(width: 280, height: 480) : NSSize(width: 400, height: 225)

      if self.panel == nil || self.store == nil {
        let store = FloatingPlayerStore()
        store.onRequestEpisode = { [weak self] idx in
          self?.channel?.invokeMethod("onSelectEpisode", arguments: ["index": idx])
        }
        store.onToggleFavorite = { [weak self] in
          self?.channel?.invokeMethod("onToggleFavorite", arguments: nil)
        }
        store.onProgressTick = { [weak self] posMs, durMs in
          self?.channel?.invokeMethod("onProgress", arguments: ["positionMs": posMs, "durationMs": durMs])
        }
        store.onRestoreToMain = { [weak self] posMs, playing, rate in
          self?.closePanel(notifyFlutter: false)
          self?.mainWindow?.makeKeyAndOrderFront(nil)
          NSApp.activate(ignoringOtherApps: true)
          self?.channel?.invokeMethod("onRestoreToMain", arguments: [
            "positionMs": posMs,
            "playing": playing,
            "rate": rate,
          ])
        }
        store.onClosePanel = { [weak self] posMs in
          self?.closePanel(notifyFlutter: true, lastPositionMs: posMs)
        }
        store.onPlaybackError = { [weak self] msg in
          self?.channel?.invokeMethod("onPlaybackError", arguments: ["error": msg])
        }
        store.onApplyWindowStyle = { [weak self] gameSuperTop, opacity in
          self?.applyWindowStyle(gameSuperTop: gameSuperTop, opacity: opacity)
        }
        self.store = store

        let screenFrame = (self.mainWindow?.screen ?? NSScreen.main)?.visibleFrame
          ?? NSRect(x: 0, y: 0, width: 1440, height: 900)
        let origin = NSPoint(
          x: screenFrame.maxX - targetSize.width - 28,
          y: screenFrame.minY + 34
        )
        let panel = FloatingVideoPanel(
          contentRect: NSRect(origin: origin, size: targetSize),
          styleMask: [.nonactivatingPanel, .borderless, .resizable],
          backing: .buffered,
          defer: false
        )
        panel.isOpaque = false
        panel.backgroundColor = .clear
        panel.hasShadow = true
        panel.isFloatingPanel = true
        panel.hidesOnDeactivate = false
        panel.worksWhenModal = true
        panel.isMovableByWindowBackground = true
        panel.minSize = minSize
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .ignoresCycle]
        panel.contentView = NSHostingView(rootView: FloatingPlayerOverlayView(store: store))
        self.panel = panel
        self.applyWindowStyle(gameSuperTop: store.gameSuperTop, opacity: store.panelOpacity)
      } else if let panel = self.panel {
        panel.minSize = minSize
        if (self.store?.isVertical ?? true) != isVertical {
          var f = panel.frame
          f.size = targetSize
          panel.setFrame(f, display: true, animate: true)
        }
      }

      self.loadEpisode(args: args, url: url)
      self.panel?.orderFrontRegardless()
    }
  }

  private func loadEpisode(args: [String: Any], url: String) {
    DispatchQueue.main.async { [weak self] in
      guard let store = self?.store else { return }
      let headers = (args["headers"] as? [String: String]) ?? [:]
      let title = args["title"] as? String
      let epTitle = (args["episodeTitle"] as? String) ?? ""
      let epIndex = (args["episodeIndex"] as? Int) ?? 0
      let epCount = (args["episodeCount"] as? Int) ?? 0
      let epNames = args["episodeNames"] as? [String]
      let fav = args["isFavorited"] as? Bool
      let posMs = (args["positionMs"] as? Int) ?? 0
      let rate = (args["rate"] as? Double) ?? 1.0
      let vol = args["volume"] as? Double
      let isVert = args["isVertical"] as? Bool
      let isLive = (args["isLive"] as? Bool) ?? false
      store.loadStream(
        urlString: url,
        headers: headers,
        title: title,
        episodeTitle: epTitle,
        episodeIndex: epIndex,
        episodeCount: epCount,
        episodeNames: epNames,
        isFavorited: fav,
        positionMs: posMs,
        rate: rate,
        volume: vol,
        isVertical: isVert,
        isLive: isLive
      )
    }
  }

  private func applyWindowStyle(gameSuperTop: Bool, opacity: Double) {
    DispatchQueue.main.async { [weak self] in
      guard let panel = self?.panel else { return }
      // `.statusBar` / `.screenSaver` floats above fullscreen spaces AND borderless/fullscreen games!
      panel.level = gameSuperTop ? .screenSaver : .floating
      panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .ignoresCycle]
      panel.alphaValue = CGFloat(max(0.35, min(1.0, opacity)))
      panel.orderFrontRegardless()
    }
  }

  private func closePanel(notifyFlutter: Bool, lastPositionMs: Int = 0) {
    DispatchQueue.main.async { [weak self] in
      guard let self = self else { return }
      let pos = lastPositionMs > 0 ? lastPositionMs : Int((self.store?.currentSeconds ?? 0) * 1000)
      self.store?.cleanup()
      self.store = nil
      self.panel?.orderOut(nil)
      self.panel?.close()
      self.panel = nil
      if notifyFlutter {
        self.channel?.invokeMethod("onClosed", arguments: ["positionMs": pos])
      }
    }
  }
}
