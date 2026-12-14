package dev.astralrecord.builder.ui;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** ModMenu 導入時に MOD 一覧の「設定」ボタンから AstralBuilderSettingsScreen を開く連携エントリーポイント。 */
public final class AstralModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return AstralBuilderSettingsScreen::new;
    }
}
