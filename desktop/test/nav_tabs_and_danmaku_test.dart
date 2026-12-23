import 'package:flutter_test/flutter_test.dart';
import 'package:iduanju_desktop/core/app_controller.dart';
import 'package:iduanju_desktop/core/models.dart';
import 'package:iduanju_desktop/widgets/danmaku_overlay.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  group('NavTab custom ordering, naming & Sync v2 helpers', () {
    test('canonical key mapping covers all rail tabs including profile <-> plugins', () {
      expect(AppController.navTabCanonicalKey(NavTab.home), 'home');
      expect(AppController.navTabCanonicalKey(NavTab.discover), 'discover');
      expect(AppController.navTabCanonicalKey(NavTab.comic), 'comic');
      expect(AppController.navTabCanonicalKey(NavTab.novel), 'novel');
      expect(AppController.navTabCanonicalKey(NavTab.music), 'music');
      expect(AppController.navTabCanonicalKey(NavTab.telegram), 'telegram');
      expect(AppController.navTabCanonicalKey(NavTab.plugins), 'profile');

      for (final tab in AppController.defaultRailTabOrder) {
        final key = AppController.navTabCanonicalKey(tab);
        expect(AppController.navTabFromCanonicalKey(key), tab);
      }
      expect(AppController.navTabFromCanonicalKey('unknown_mobile_tab'), isNull);
    });

    test('resolveOrderedNavTabs respects saved order, filters hidden/foreign keys, appends new tabs', () {
      final visible = <NavTab>[
        NavTab.home,
        NavTab.discover,
        NavTab.music,
        NavTab.telegram,
        NavTab.plugins,
      ];

      final ordered = AppController.resolveOrderedNavTabs(
        savedOrder: const ['music', 'live', 'profile', 'comic', 'home', 'music'],
        visibleTabs: visible,
      );

      expect(ordered, [
        NavTab.music,
        NavTab.plugins,
        NavTab.home,
        NavTab.discover,
        NavTab.telegram,
      ]);
    });

    test('resolveNavTabLabel and clampNavTabLabel handle custom labels, blanks, and 12-char cap', () {
      final labels = {'home': '短剧大厅', 'profile': '  ', 'music': '音乐殿堂'};
      expect(AppController.resolveNavTabLabel(NavTab.home, labels), '短剧大厅');
      expect(AppController.resolveNavTabLabel(NavTab.plugins, labels), '我的');
      expect(AppController.resolveNavTabLabel(NavTab.music, labels), '音乐殿堂');
      expect(AppController.resolveNavTabLabel(NavTab.discover, labels), '找剧');

      expect(AppController.clampNavTabLabel('一二三四五六七八九十甲乙丙丁'), '一二三四五六七八九十甲乙');
      expect(AppController.clampNavTabLabel('  短剧  '), '短剧');
      expect(AppController.clampNavTabLabel('   '), '');
    });

    test('mergeBottomTabOrderForSave and mergeBottomTabLabelsForSave preserve foreign keys', () {
      final mergedOrder = AppController.mergeBottomTabOrderForSave(
        desktopOrder: const ['discover', 'home', 'profile'],
        existingOrder: const ['home', 'live', 'shortdrama', 'profile'],
      );
      expect(mergedOrder, ['discover', 'home', 'profile', 'live', 'shortdrama']);

      final mergedLabels = AppController.mergeBottomTabLabelsForSave(
        desktopLabels: const {
          'home': '首页', // equals default -> omitted
          'discover': '寻剧',
          'music': '   ', // blank -> omitted
        },
        existingLabels: const {
          'live': '直播台',
          'home': '旧首页',
        },
      );
      expect(mergedLabels, {'live': '直播台', 'discover': '寻剧'});
    });

    test('AppSettings serializes and patches bottomTabOrder & bottomTabLabels including empty resets', () {
      const defaults = AppSettings();
      expect(defaults.bottomTabOrder, isEmpty);
      expect(defaults.bottomTabLabels, isEmpty);

      final custom = defaults.copyWith(
        bottomTabOrder: const ['music', 'home', 'profile'],
        bottomTabLabels: const {'home': '看剧', 'profile': '偏好'},
      );
      final patch = custom.changedFieldsSince(defaults);
      expect(patch, {
        'bottomTabOrder': ['music', 'home', 'profile'],
        'bottomTabLabels': {'home': '看剧', 'profile': '偏好'},
      });

      final roundtrip = AppSettings.fromJson(custom.toJson());
      expect(roundtrip.bottomTabOrder, ['music', 'home', 'profile']);
      expect(roundtrip.bottomTabLabels, {'home': '看剧', 'profile': '偏好'});

      final reset = custom.copyWith(bottomTabOrder: const [], bottomTabLabels: const {});
      final resetPatch = reset.changedFieldsSince(custom);
      expect(resetPatch, {'bottomTabOrder': <String>[], 'bottomTabLabels': <String, String>{}});
    });
  });

  group('DanmakuOverlay continuous virtual timeline & lane carry-over', () {
    test('DanmakuStageTimeline retains in-flight ep N comments and carries over lane clearance to ep N+1', () {
      final timeline = DanmakuStageTimeline();
      double measure(String text, bool isHot) => text.length * 16.0;

      // Ep 1 (60s): one early expired comment + one tail comment entering right before ep 1 ends.
      timeline.scheduleBatch(
        items: const [
          DanmakuItem(time: 5.0, text: '片头弹幕'),
          DanmakuItem(time: 59.0, text: '第一集结尾精彩反转不要走开'),
        ],
        width: 800,
        height: 180,
        fontSize: 20,
        speedMult: 1.0,
        compact: false,
        measureTextWidth: measure,
      );

      expect(timeline.entries.length, 2);
      final tailEp1 = timeline.entries.last;
      expect(tailEp1.lane, 0);
      expect(timeline.laneTailClearAt[0], greaterThan(60.2));

      // Seamless advance ep 1 -> ep 2 at t = 60.0s.
      timeline.advanceSeamless(advanceBy: 60.0, currentStageClockSec: 60.0);
      expect(timeline.stageOffset, closeTo(60.0, 1e-6));
      // Early ep 1 comment (ended long before 60s) pruned; tail ep 1 comment kept in-flight!
      expect(timeline.entries.map((e) => e.text), ['第一集结尾精彩反转不要走开']);

      // Schedule ep 2: first comment at t = 0.2s (virtual 60.2s) collides with lane 0's tail -> MUST pick lane 1!
      // Second comment at t = 6.0s (virtual 66.0s) arrives after lane 0 cleared -> can reuse lane 0!
      timeline.scheduleBatch(
        items: const [
          DanmakuItem(time: 0.2, text: '第二集无缝开场'),
          DanmakuItem(time: 6.0, text: '继续追更'),
        ],
        width: 800,
        height: 180,
        fontSize: 20,
        speedMult: 1.0,
        compact: false,
        preserveExisting: true,
        currentStageClockSec: 60.0,
        measureTextWidth: measure,
      );

      expect(timeline.entries.length, 3);
      final ep1Retained = timeline.entries.firstWhere((e) => e.text == '第一集结尾精彩反转不要走开');
      final ep2First = timeline.entries.firstWhere((e) => e.text == '第二集无缝开场');
      final ep2Later = timeline.entries.firstWhere((e) => e.text == '继续追更');

      expect(ep1Retained.lane, 0);
      expect(ep1Retained.time, closeTo(59.0, 1e-6));
      expect(ep2First.time, closeTo(60.2, 1e-6));
      expect(ep2First.lane, 1, reason: 'lane 0 tail from ep 1 is still entering; ep 2 must carry over clearance');
      expect(ep2Later.time, closeTo(66.0, 1e-6));
      expect(ep2Later.lane, 0, reason: 'lane 0 is clear by virtual t = 66s');
    });

    testWidgets('DanmakuOverlay stays mounted across seamless advance, resists stale position, and resets on manual jump', (tester) async {
      var playback = const DanmakuPlaybackState(
        position: Duration(seconds: 59),
        playing: true,
        buffering: false,
        rate: 1.0,
      );

      const ep1Items = [
        DanmakuItem(time: 59.0, text: '第一集结尾不断流弹幕测试长文案'),
      ];
      const ep2Items = [
        DanmakuItem(time: 0.1, text: '第二集首句弹幕'),
      ];
      const ep3Items = [
        DanmakuItem(time: 0.5, text: '手动切集第三集弹幕'),
      ];

      Widget buildOverlay({
        required List<DanmakuItem> items,
        required int seq,
        required bool seamless,
        double prevDur = 0.0,
      }) {
        return MaterialApp(
          home: Scaffold(
            body: SizedBox(
              width: 800,
              height: 220,
              child: DanmakuOverlay(
                key: const ValueKey('danmaku_overlay'),
                items: items,
                playbackStateReader: () => playback,
                opacity: 0.9,
                fontSize: 20,
                topAreaRatio: 0.25,
                transitionSeq: seq,
                isSeamlessAdvance: seamless,
                previousEpisodeDurationSec: prevDur,
              ),
            ),
          ),
        );
      }

      await tester.pumpWidget(buildOverlay(items: ep1Items, seq: 0, seamless: false));
      final state1 = tester.state(find.byKey(const ValueKey('danmaku_overlay'))) as dynamic;

      // Advance 1s to the very end of ep 1 (t = 60.0s).
      playback = const DanmakuPlaybackState(
        position: Duration(seconds: 60),
        playing: true,
        buffering: false,
      );
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(milliseconds: 500));

      // Seamless auto-advance to ep 2 while mpv momentarily still reports stale 59.95s from ep 1!
      playback = const DanmakuPlaybackState(
        position: Duration(milliseconds: 59950),
        playing: true,
        buffering: false,
      );
      await tester.pumpWidget(
        buildOverlay(items: ep2Items, seq: 1, seamless: true, prevDur: 60.0),
      );
      final state2 = tester.state(find.byKey(const ValueKey('danmaku_overlay'))) as dynamic;
      expect(identical(state1, state2), isTrue, reason: 'DanmakuOverlay must never unmount on seamless advance');

      await tester.pump(const Duration(milliseconds: 50));
      // Stale 59.95s must NOT push stage clock to ~120s!
      expect(state2.debugStageClockSec as double, greaterThanOrEqualTo(60.0));
      expect(state2.debugStageClockSec as double, lessThan(65.0));

      final timeline = state2.debugTimeline as DanmakuStageTimeline;
      expect(timeline.stageOffset, closeTo(60.0, 1e-6));
      expect(timeline.entries.length, 2);
      final ep1Entry = timeline.entries.firstWhere((e) => e.text == '第一集结尾不断流弹幕测试长文案');
      final ep2Entry = timeline.entries.firstWhere((e) => e.text == '第二集首句弹幕');
      expect(ep1Entry.lane, 0);
      expect(ep2Entry.lane, 1, reason: 'ep 2 comment must inherit ep 1 lane 0 occupancy');

      // Now mpv resets position to 0.2s of ep 2 -> stage clock smoothly tracks 60.2s.
      playback = const DanmakuPlaybackState(
        position: Duration(milliseconds: 200),
        playing: true,
        buffering: false,
      );
      await tester.pump(const Duration(milliseconds: 100));
      expect(state2.debugStageClockSec as double, closeTo(60.2, 0.5));

      // Manual jump to ep 3 -> clears in-flight comments and resets virtual stage clock to t = 0.
      playback = const DanmakuPlaybackState(
        position: Duration.zero,
        playing: true,
        buffering: false,
      );
      await tester.pumpWidget(buildOverlay(items: ep3Items, seq: 2, seamless: false));
      await tester.pump();
      expect(timeline.stageOffset, 0.0);
      expect(state2.debugStageClockSec as double, closeTo(0.0, 0.1));
      expect(timeline.entries.map((e) => e.text), ['手动切集第三集弹幕']);
      expect(timeline.entries.first.lane, 0);
    });

    test('resolveCompletedAutoNextIndex advances deterministically without double-fire', () {
      expect(
        AppController.resolveCompletedAutoNextIndex(
          completed: true,
          openingVideo: false,
          advancingFromCompletion: false,
          isPlayingLive: false,
          autoNextEpisode: true,
          sleepTimerMode: 0,
          activeEpisodeIndex: 0,
          episodeCount: 3,
        ),
        1,
      );
      expect(
        AppController.resolveCompletedAutoNextIndex(
          completed: true,
          openingVideo: false,
          advancingFromCompletion: true,
          isPlayingLive: false,
          autoNextEpisode: true,
          sleepTimerMode: 0,
          activeEpisodeIndex: 0,
          episodeCount: 3,
        ),
        isNull,
      );
      expect(
        AppController.resolveCompletedAutoNextIndex(
          completed: true,
          openingVideo: false,
          advancingFromCompletion: false,
          isPlayingLive: false,
          autoNextEpisode: true,
          sleepTimerMode: -1,
          activeEpisodeIndex: 0,
          episodeCount: 3,
        ),
        isNull,
      );
      expect(
        AppController.resolveCompletedAutoNextIndex(
          completed: true,
          openingVideo: false,
          advancingFromCompletion: false,
          isPlayingLive: false,
          autoNextEpisode: true,
          sleepTimerMode: 0,
          activeEpisodeIndex: 2,
          episodeCount: 3,
        ),
        isNull,
      );
      expect(
        AppController.resolveCompletedAutoNextIndex(
          completed: true,
          openingVideo: false,
          advancingFromCompletion: false,
          isPlayingLive: true,
          autoNextEpisode: true,
          sleepTimerMode: 0,
          activeEpisodeIndex: 0,
          episodeCount: 3,
        ),
        isNull,
      );
    });

    test('isPrematureVideoCompletion treats a mid-episode EOF as an interruption', () {
      // 47 分钟的一集播到第 17 分钟就 EOF：是流断了，不是本集播完（对齐安卓 brokeOff）。
      expect(
        AppController.isPrematureVideoCompletion(
          positionMs: 17 * 60 * 1000,
          durationMs: 47 * 60 * 1000,
          knownDurationSec: 47 * 60,
          lastPlaybackErrorAtMs: null,
          nowMs: 1000000,
        ),
        isTrue,
      );
      // 正常播完：剩余为 0 / 只有几百毫秒。
      expect(
        AppController.isPrematureVideoCompletion(
          positionMs: 47 * 60 * 1000,
          durationMs: 47 * 60 * 1000,
          knownDurationSec: 47 * 60,
          lastPlaybackErrorAtMs: null,
          nowMs: 1000000,
        ),
        isFalse,
      );
      // 片尾 5% / 15s 内结束算正常播完（与安卓 max(15s, 总时长 5%) 一致）。
      expect(
        AppController.isPrematureVideoCompletion(
          positionMs: (47 * 60 - 60) * 1000,
          durationMs: 47 * 60 * 1000,
          knownDurationSec: 47 * 60,
          lastPlaybackErrorAtMs: null,
          nowMs: 1000000,
        ),
        isFalse,
      );
      // 时长未知（duration 还没上报）时，靠「结束前 15 秒内收到过流/网络报错」判定。
      expect(
        AppController.isPrematureVideoCompletion(
          positionMs: 17 * 60 * 1000,
          durationMs: 0,
          knownDurationSec: 0,
          lastPlaybackErrorAtMs: 1000000 - 3000,
          nowMs: 1000000,
        ),
        isTrue,
      );
      // 很久以前的报错不算（避免片尾正常结束时误判）。
      expect(
        AppController.isPrematureVideoCompletion(
          positionMs: 47 * 60 * 1000,
          durationMs: 47 * 60 * 1000,
          knownDurationSec: 47 * 60,
          lastPlaybackErrorAtMs: 1000000 - 60000,
          nowMs: 1000000,
        ),
        isFalse,
      );
    });
  });
}
