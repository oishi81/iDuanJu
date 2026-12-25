part of '../desktop_shell.dart';

extension _DesktopShellCommandPaletteExt on _DesktopShellState {
  Widget _buildCommandPalette(IdjColors c, AppController ctrl) {
    if (ctrl.searchQuery != _lastSyncedSearchQuery) {
      _lastSyncedSearchQuery = ctrl.searchQuery;
      if (_cmdSearchCtrl.text != ctrl.searchQuery) {
        _cmdSearchCtrl.value = TextEditingValue(
          text: ctrl.searchQuery,
          selection: TextSelection.collapsed(offset: ctrl.searchQuery.length),
        );
      }
    }
    final allSearchable = ctrl.allVideoSources;
    final folders = ctrl.settings.homeFolders;
    final pinnedIds = ctrl.settings.pinnedSearchSources;
    final quickSources = <(String, String, String)>[];
    for (final pid in pinnedIds) {
      final hit = allSearchable.where((s) => s.$1 == pid).firstOrNull;
      if (hit != null) quickSources.add(hit);
    }
    if (ctrl.searchPluginId.isNotEmpty && !ctrl.searchPluginId.startsWith('folder:')) {
      final cur = allSearchable.where((s) => s.$1 == ctrl.searchPluginId).firstOrNull;
      if (cur != null && !quickSources.any((s) => s.$1 == cur.$1)) quickSources.insert(0, cur);
    }
    for (final s in allSearchable) {
      if (quickSources.length >= 4) break;
      if (!quickSources.any((x) => x.$1 == s.$1)) quickSources.add(s);
    }

    return ConstrainedBox(
      key: const ValueKey('cmd_palette'),
      constraints: const BoxConstraints(maxWidth: 640, maxHeight: 560),
      child: YMDockSurface(
        radius: 20,
        padding: const EdgeInsets.all(16),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            YMTextField(
              controller: _cmdSearchCtrl,
              focusNode: _cmdSearchFocus,
              placeholder: '搜索短剧、影视、音乐（输入 @片源名 可直接锁定片源）…',
              leadingIcon: Icons.search_rounded,
              onChanged: (q) {
                final trimmed = q.trimLeft();
                _suggestTimer?.cancel();
                if (!trimmed.startsWith('@')) {
                  if (trimmed.isEmpty) {
                    if (ctrl.searchSuggestions.isNotEmpty) {
                      ctrl.fetchSuggestions('');
                    }
                  } else {
                    _suggestTimer = Timer(const Duration(milliseconds: 280), () {
                      ctrl.fetchSuggestions(q);
                    });
                  }
                }
              },
              onSubmitted: (q) {
                _suggestTimer?.cancel();
                _lastSyncedSearchQuery = q.trim();
                ctrl.searchAllMedia(q);
                ctrl.searchMusic(q);
              },
            ),
            ValueListenableBuilder<TextEditingValue>(
              valueListenable: _cmdSearchCtrl,
              builder: (_, val, _) {
                final rawQ = val.text.trimLeft();
                final atCandidates = (rawQ.startsWith('@') && !rawQ.contains(' '))
                    ? allSearchable
                          .where((s) {
                            final kw = rawQ.substring(1).toLowerCase();
                            final disp = ctrl.displaySourceName(s.$1, s.$2).toLowerCase();
                            return kw.isEmpty || disp.contains(kw) || s.$1.toLowerCase().contains(kw);
                          })
                          .take(6)
                          .toList()
                    : const <(String, String, String)>[];
                if (atCandidates.isEmpty) return const SizedBox.shrink();
                return Padding(
                  padding: const EdgeInsets.only(top: 8),
                  child: Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    children: [
                      Padding(
                        padding: const EdgeInsets.only(top: 4),
                        child: Text('@锁定片源:', style: TextStyle(color: c.secondary, fontSize: 11.5)),
                      ),
                      ...atCandidates.map(
                        (s) => YMControlSurface(
                          radius: 999,
                          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                          onTap: () {
                            _cmdSearchCtrl.clear();
                            ctrl.setSearchPluginFilter(s.$1);
                            _cmdSearchFocus.requestFocus();
                          },
                          child: Text(
                            ctrl.displaySourceName(s.$1, s.$2),
                            style: TextStyle(color: c.accent, fontSize: 12, fontWeight: FontWeight.w700),
                          ),
                        ),
                      ),
                    ],
                  ),
                );
              },
            ),
            if (allSearchable.isNotEmpty) ...[
              const SizedBox(height: 10),
              Row(
                children: [
                  Expanded(
                    child: HorizontalWheelScrollView(
                      height: 30,
                      showArrows: false,
                      child: Row(
                        children: [
                          YMControlSurface(
                            radius: 999,
                            focused: ctrl.searchPluginId.isEmpty,
                            padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 4),
                            onTap: () => ctrl.setSearchPluginFilter(''),
                            child: Text(
                              '全站并发',
                              style: TextStyle(
                                color: ctrl.searchPluginId.isEmpty ? c.accent : c.secondary,
                                fontSize: 11.5,
                                fontWeight: ctrl.searchPluginId.isEmpty ? FontWeight.w700 : FontWeight.w500,
                              ),
                            ),
                          ),
                          ...folders.map((f) {
                            final tok = 'folder:${f.id}';
                            final on = ctrl.searchPluginId == tok;
                            return Padding(
                              padding: const EdgeInsets.only(left: 6),
                              child: YMControlSurface(
                                radius: 999,
                                focused: on,
                                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                                onTap: () => ctrl.setSearchPluginFilter(tok),
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    Icon(Icons.folder_rounded, size: 12, color: on ? c.accent : c.secondary),
                                    const SizedBox(width: 4),
                                    Text(
                                      '${f.name} ${f.sourceKeys.length}',
                                      style: TextStyle(
                                        color: on ? c.accent : c.secondary,
                                        fontSize: 11.5,
                                        fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            );
                          }),
                          ...quickSources.map((s) {
                            final on = ctrl.searchPluginId == s.$1;
                            final starred = ctrl.isPinnedSearchSource(s.$1);
                            return Padding(
                              padding: const EdgeInsets.only(left: 6),
                              child: YMControlSurface(
                                radius: 999,
                                focused: on,
                                padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 4),
                                onTap: () => ctrl.setSearchPluginFilter(s.$1),
                                child: Text(
                                  '${starred ? "★ " : ""}${ctrl.displaySourceName(s.$1, s.$2)}',
                                  style: TextStyle(
                                    color: on ? c.accent : c.secondary,
                                    fontSize: 11.5,
                                    fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                                  ),
                                ),
                              ),
                            );
                          }),
                        ],
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  YMControlSurface(
                    radius: 999,
                    focused: _cmdPickerOpen,
                    padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 4),
                    onTap: () => _rebuild(() {
                      _cmdPickerOpen = !_cmdPickerOpen;
                      if (_cmdPickerOpen) _cmdPickerFilterCtrl.clear();
                    }),
                    child: Text(
                      '指定片源 (${allSearchable.length}) ${_cmdPickerOpen ? "▴" : "▾"}',
                      style: TextStyle(color: c.text, fontSize: 11.5, fontWeight: FontWeight.w700),
                    ),
                  ),
                ],
              ),
            ],
            if (_cmdPickerOpen) ...[
              const SizedBox(height: 10),
              Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: c.surface.withValues(alpha: 0.86),
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(color: c.hairline),
                ),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    YMTextField(
                      controller: _cmdPickerFilterCtrl,
                      placeholder: '输入片源名称或 ID 秒筛 · 点右侧 ★ 钉在搜索栏前排…',
                      leadingIcon: Icons.filter_alt_outlined,
                    ),
                    const SizedBox(height: 8),
                    ConstrainedBox(
                      constraints: const BoxConstraints(maxHeight: 168),
                      child: ValueListenableBuilder<TextEditingValue>(
                        valueListenable: _cmdPickerFilterCtrl,
                        builder: (_, val, _) {
                          final fq = val.text.trim().toLowerCase();
                          final filtered = fq.isEmpty
                              ? allSearchable
                              : allSearchable.where((s) {
                                  final disp = ctrl.displaySourceName(s.$1, s.$2).toLowerCase();
                                  return disp.contains(fq) ||
                                      s.$2.toLowerCase().contains(fq) ||
                                      s.$1.toLowerCase().contains(fq);
                                }).toList();
                          return GridView.builder(
                            shrinkWrap: true,
                            itemCount: filtered.length,
                            gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
                              crossAxisCount: 3,
                              mainAxisSpacing: 6,
                              crossAxisSpacing: 6,
                              childAspectRatio: 4.3,
                            ),
                            itemBuilder: (_, idx) {
                              final s = filtered[idx];
                              final sel = ctrl.searchPluginId == s.$1;
                              final starred = ctrl.isPinnedSearchSource(s.$1);
                              return YMControlSurface(
                                radius: 10,
                                focused: sel,
                                padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
                                onTap: () {
                                  _rebuild(() => _cmdPickerOpen = false);
                                  ctrl.setSearchPluginFilter(s.$1);
                                },
                                child: Row(
                                  children: [
                                    Expanded(
                                      child: Text(
                                        ctrl.displaySourceName(s.$1, s.$2),
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: TextStyle(
                                          color: sel ? c.accent : c.text,
                                          fontSize: 12,
                                          fontWeight: sel ? FontWeight.w700 : FontWeight.w500,
                                        ),
                                      ),
                                    ),
                                    GestureDetector(
                                      onTap: () => ctrl.togglePinnedSearchSource(s.$1),
                                      child: Padding(
                                        padding: const EdgeInsets.only(left: 4),
                                        child: Text(
                                          '★',
                                          style: TextStyle(color: starred ? c.accent : c.tertiary, fontSize: 13),
                                        ),
                                      ),
                                    ),
                                  ],
                                ),
                              );
                            },
                          );
                        },
                      ),
                    ),
                  ],
                ),
              ),
            ],
            const SizedBox(height: 12),
            if (ctrl.searchingMedia)
              const YMSearchPaletteSkeleton()
            else if (ctrl.searchResults.isNotEmpty) ...[
              if (ctrl.searchPluginId.isEmpty || ctrl.searchPluginId.startsWith('folder:')) ...[
                Builder(
                  builder: (_) {
                    final groups = SearchResultGrouper.group(
                      ctrl.searchResults,
                      pinnedSourceIds: ctrl.settings.pinnedSearchSources.toSet(),
                    );
                    return Padding(
                      padding: const EdgeInsets.only(bottom: 8),
                      child: Row(
                        children: [
                          Text(
                            (_groupSameTitle
                                    ? '已聚合 ${groups.length} 部（共 ${ctrl.searchResults.length} 条）'
                                    : '平铺显示 · 共 ${ctrl.searchResults.length} 条') +
                                (ctrl.searchHiddenCount > 0
                                    ? ' · 已隐藏 ${ctrl.searchHiddenCount} 条不相关'
                                    : ''),
                            style: TextStyle(color: c.secondary, fontSize: 11.5, fontWeight: FontWeight.w600),
                          ),
                          const Spacer(),
                          YMControlSurface(
                            radius: 999,
                            focused: _groupSameTitle,
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 3.5),
                            onTap: () => _rebuild(() => _groupSameTitle = !_groupSameTitle),
                            child: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Icon(
                                  _groupSameTitle ? Icons.layers_rounded : Icons.view_list_rounded,
                                  size: 12.5,
                                  color: _groupSameTitle ? c.accent : c.secondary,
                                ),
                                const SizedBox(width: 4),
                                Text(
                                  _groupSameTitle ? '同名聚合' : '平铺显示',
                                  style: TextStyle(
                                    color: _groupSameTitle ? c.accent : c.secondary,
                                    fontSize: 11.5,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              ],
              Flexible(
                child: Builder(
                  builder: (_) {
                    final isMulti = ctrl.searchPluginId.isEmpty || ctrl.searchPluginId.startsWith('folder:');
                    final useGrouped = isMulti && _groupSameTitle;
                    final groups = useGrouped
                        ? SearchResultGrouper.group(
                            ctrl.searchResults,
                            pinnedSourceIds: ctrl.settings.pinnedSearchSources.toSet(),
                          )
                        : const <SearchResultGroup>[];
                    final rowCount = useGrouped ? groups.length : ctrl.searchResults.length;
                    String labelOf(String pluginId) {
                      final hit = allSearchable.where((s) => s.$1 == pluginId).firstOrNull;
                      return hit != null ? ctrl.displaySourceName(hit.$1, hit.$2) : pluginId.split('.').last;
                    }

                    return ListView.separated(
                      shrinkWrap: true,
                      itemCount: rowCount + (ctrl.searchHasMore ? 1 : 0),
                      separatorBuilder: (_, _) => Divider(color: c.hairline, height: 1),
                      itemBuilder: (_, i) {
                        if (i == rowCount) {
                          return Padding(
                            padding: const EdgeInsets.symmetric(vertical: 10),
                            child: Center(
                              child: ctrl.loadingMoreSearch
                                  ? const YMLoadMoreSkeletonPill(label: '加载下一页搜索结果…')
                                  : YMControlSurface(
                                      radius: 999,
                                      padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 7),
                                      onTap: () => ctrl.searchAllMedia(ctrl.searchQuery, loadMore: true),
                                      child: Text(
                                        '加载更多搜索结果',
                                        style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                                      ),
                                    ),
                            ),
                          );
                        }
                        if (useGrouped) {
                          final group = groups[i];
                          final item = group.primary;
                          final expanded = _expandedSearchGroups.contains(group.key);
                          return Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              ListTile(
                                dense: true,
                                leading: item.cover.isNotEmpty
                                    ? ClipRRect(
                                        borderRadius: BorderRadius.circular(6),
                                        child: Image.network(
                                          item.cover,
                                          width: 32,
                                          height: 42,
                                          fit: BoxFit.cover,
                                          errorBuilder: (_, _, _) => const SizedBox(width: 32),
                                        ),
                                      )
                                    : null,
                                title: Text(
                                  item.title,
                                  style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                                ),
                                subtitle: Text(
                                  item.displayMeta.isNotEmpty ? item.displayMeta : item.remarks,
                                  style: TextStyle(color: c.secondary, fontSize: 12),
                                ),
                                trailing: group.sourceCount > 1
                                    ? YMControlSurface(
                                        radius: 999,
                                        focused: true,
                                        padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3.5),
                                        onTap: () => _rebuild(() {
                                          if (expanded) {
                                            _expandedSearchGroups.remove(group.key);
                                          } else {
                                            _expandedSearchGroups.add(group.key);
                                          }
                                        }),
                                        child: Text(
                                          '${group.sourceCount} 源 ${expanded ? "▴" : "▾"}',
                                          style: TextStyle(
                                            color: c.accent,
                                            fontSize: 11.5,
                                            fontWeight: FontWeight.w700,
                                          ),
                                        ),
                                      )
                                    : Text(
                                        labelOf(item.pluginId),
                                        style: IdjFonts.monoStyle(color: c.tertiary, fontSize: 11),
                                      ),
                                onTap: () {
                                  if (group.sourceCount > 1) {
                                    _rebuild(() {
                                      if (expanded) {
                                        _expandedSearchGroups.remove(group.key);
                                      } else {
                                        _expandedSearchGroups.add(group.key);
                                      }
                                    });
                                  } else {
                                    ctrl.setCommandPalette(false);
                                    ctrl.openDetail(item);
                                  }
                                },
                              ),
                              if (group.sourceCount > 1 && expanded)
                                Padding(
                                  padding: const EdgeInsets.fromLTRB(48, 0, 12, 10),
                                  child: Wrap(
                                    spacing: 7,
                                    runSpacing: 7,
                                    children: group.items.map((variant) {
                                      final meta = variant.remarks.isNotEmpty
                                          ? variant.remarks
                                          : (variant.displayMeta.isNotEmpty ? variant.displayMeta : '');
                                      return YMControlSurface(
                                        radius: 10,
                                        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                                        onTap: () {
                                          ctrl.setCommandPalette(false);
                                          ctrl.openDetail(variant);
                                        },
                                        child: Row(
                                          mainAxisSize: MainAxisSize.min,
                                          children: [
                                            Text(
                                              labelOf(variant.pluginId),
                                              style: TextStyle(
                                                color: c.accent,
                                                fontSize: 11.5,
                                                fontWeight: FontWeight.w700,
                                              ),
                                            ),
                                            if (meta.isNotEmpty) ...[
                                              Text(' · ', style: TextStyle(color: c.tertiary, fontSize: 11)),
                                              ConstrainedBox(
                                                constraints: const BoxConstraints(maxWidth: 160),
                                                child: Text(
                                                  meta,
                                                  maxLines: 1,
                                                  overflow: TextOverflow.ellipsis,
                                                  style: TextStyle(color: c.secondary, fontSize: 11),
                                                ),
                                              ),
                                            ],
                                          ],
                                        ),
                                      );
                                    }).toList(),
                                  ),
                                ),
                            ],
                          );
                        }
                        final item = ctrl.searchResults[i];
                        return ListTile(
                          dense: true,
                          leading: item.cover.isNotEmpty
                              ? ClipRRect(
                                  borderRadius: BorderRadius.circular(6),
                                  child: Image.network(
                                    item.cover,
                                    width: 32,
                                    height: 42,
                                    fit: BoxFit.cover,
                                    errorBuilder: (_, _, _) => const SizedBox(width: 32),
                                  ),
                                )
                              : null,
                          title: Text(
                            item.title,
                            style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                          ),
                          subtitle: Text(
                            item.displayMeta.isNotEmpty ? item.displayMeta : item.remarks,
                            style: TextStyle(color: c.secondary, fontSize: 12),
                          ),
                          trailing: Text(
                            labelOf(item.pluginId),
                            style: IdjFonts.monoStyle(color: c.tertiary, fontSize: 11),
                          ),
                          onTap: () {
                            ctrl.setCommandPalette(false);
                            ctrl.openDetail(item);
                          },
                        );
                      },
                    );
                  },
                ),
              ),
            ] else if (ctrl.searchSuggestions.isNotEmpty)
              Flexible(
                child: ListView.separated(
                  shrinkWrap: true,
                  itemCount: ctrl.searchSuggestions.length,
                  separatorBuilder: (_, _) => Divider(color: c.hairline, height: 1),
                  itemBuilder: (_, i) {
                    final item = ctrl.searchSuggestions[i];
                    return ListTile(
                      dense: true,
                      leading: Icon(Icons.auto_awesome_rounded, color: c.accent, size: 16),
                      title: Text(item.title, style: TextStyle(color: c.text, fontSize: 13.5)),
                      trailing: Text('直达详情', style: TextStyle(color: c.tertiary, fontSize: 11.5)),
                      onTap: () {
                        ctrl.setCommandPalette(false);
                        ctrl.openDetail(item);
                      },
                    );
                  },
                ),
              )
            else
              Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (ctrl.hotSearchItems.isNotEmpty) ...[
                    Text(
                      '热门剧集直达',
                      style: TextStyle(color: c.tertiary, fontSize: 11.5, fontWeight: FontWeight.w700),
                    ),
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 7,
                      runSpacing: 7,
                      children: ctrl.hotSearchItems.take(8).map((hot) {
                        return YMControlSurface(
                          radius: 999,
                          padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 5),
                          onTap: () {
                            ctrl.setCommandPalette(false);
                            ctrl.openDetail(hot);
                          },
                          child: Text(
                            hot.title,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(color: c.text, fontSize: 12),
                          ),
                        );
                      }).toList(),
                    ),
                    const SizedBox(height: 14),
                  ],
                  _QuickCmdRow(
                    icon: Icons.explore_outlined,
                    label: '打开找剧（榜单 · 7行多维筛选 · 剧星榜）',
                    onTap: () {
                      ctrl.setCommandPalette(false);
                      ctrl.setTab(NavTab.discover);
                    },
                  ),
                  _QuickCmdRow(
                    icon: Icons.album_outlined,
                    label: '打开译梦音乐台（发现 · 排行 · 典藏 · 5 源聚合）',
                    onTap: () {
                      ctrl.setCommandPalette(false);
                      ctrl.setTab(NavTab.music);
                    },
                  ),
                  _QuickCmdRow(
                    icon: Icons.qr_code_scanner_rounded,
                    label: '打开「我的」进行插件扫码登录与订阅刷新',
                    onTap: () {
                      ctrl.setCommandPalette(false);
                      ctrl.setTab(NavTab.plugins);
                    },
                  ),
                  if (ctrl.hasActiveVideo)
                    _QuickCmdRow(
                      icon: Icons.picture_in_picture_alt_rounded,
                      label: '弹出独立置顶悬浮窗（边看边找剧，支持游戏置顶）',
                      onTap: () {
                        ctrl.setCommandPalette(false);
                        ctrl.popOutFloatingVideo();
                      },
                    ),
                ],
              ),
          ],
        ),
      ),
    );
  }
}

class _QuickCmdRow extends StatelessWidget {
  final IconData icon;
  final String label;
  final VoidCallback onTap;
  const _QuickCmdRow({required this.icon, required this.label, required this.onTap});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return ListTile(
      dense: true,
      leading: Icon(icon, color: c.accent, size: 18),
      title: Text(
        label,
        style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w600),
      ),
      onTap: onTap,
    );
  }
}
