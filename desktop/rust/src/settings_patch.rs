//! `settings.update` 按字段更新：只覆盖调用方传来的顶层键。
//!
//! Dart 端只发改动过的字段，WebDAV 同步期间写回的设置不会被界面手里的旧整份设置覆盖。

use crate::models::AppSettings;
use serde_json::Value;

/// 把 `patch` 的顶层键覆盖到当前设置上；传入完整设置对象时等同整份替换。
pub fn apply_settings_patch(current: &AppSettings, patch: &Value) -> Result<AppSettings, String> {
    let fields = patch
        .as_object()
        .ok_or_else(|| "设置参数必须是 JSON 对象".to_string())?;
    let mut merged = serde_json::to_value(current).map_err(|e| format!("序列化当前设置失败：{}", e))?;
    if let Some(target) = merged.as_object_mut() {
        target.extend(fields.iter().map(|(k, v)| (k.clone(), v.clone())));
    }
    serde_json::from_value(merged).map_err(|e| format!("设置参数无效：{}", e))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn patch_only_touches_given_fields() {
        let current = AppSettings {
            show_adult: true,
            enable_tvbox: true,
            home_source_order: vec!["a".into()],
            ..Default::default()
        };
        let next = apply_settings_patch(&current, &json!({ "darkMode": false, "musicVolume": 0.4 })).unwrap();
        assert!(!next.dark_mode);
        assert!((next.music_volume - 0.4).abs() < 1e-6);
        assert!(next.show_adult, "未传的字段保持不变");
        assert!(next.enable_tvbox, "未传的字段保持不变");
        assert_eq!(next.home_source_order, vec!["a".to_string()]);
    }

    #[test]
    fn rejects_non_object_patch() {
        assert!(apply_settings_patch(&AppSettings::default(), &json!([1])).is_err());
    }

    #[test]
    fn patches_large_danmaku_font_and_speed() {
        let base = AppSettings::default();
        assert!((base.danmaku_speed - 1.0).abs() < 1e-6);
        let next = apply_settings_patch(
            &base,
            &json!({ "danmakuFontSize": 44.0, "danmakuSpeed": 1.55, "danmakuTopRatio": 1.0 }),
        )
        .unwrap();
        assert!((next.danmaku_font_size - 44.0).abs() < 1e-6);
        assert!((next.danmaku_speed - 1.55).abs() < 1e-6);
        assert!((next.danmaku_top_ratio - 1.0).abs() < 1e-6);
    }
}
