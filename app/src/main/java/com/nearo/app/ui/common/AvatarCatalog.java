package com.nearo.app.ui.common;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.nearo.app.R;

/**
 * Built-in geometric monochrome avatar set (v1 Q-006 / uiux.md §8.2).
 */
public final class AvatarCatalog {

    public static final int COUNT = 6;

    @DrawableRes
    private static final int[] DRAWABLES = {
            R.drawable.ic_avatar_0,
            R.drawable.ic_avatar_1,
            R.drawable.ic_avatar_2,
            R.drawable.ic_avatar_3,
            R.drawable.ic_avatar_4,
            R.drawable.ic_avatar_5
    };

    @StringRes
    private static final int[] DESCRIPTIONS = {
            R.string.avatar_desc_0,
            R.string.avatar_desc_1,
            R.string.avatar_desc_2,
            R.string.avatar_desc_3,
            R.string.avatar_desc_4,
            R.string.avatar_desc_5
    };

    private AvatarCatalog() {
    }

    @DrawableRes
    public static int drawableFor(int avatarId) {
        if (avatarId < 0 || avatarId >= COUNT) {
            return DRAWABLES[0];
        }
        return DRAWABLES[avatarId];
    }

    @StringRes
    public static int descriptionFor(int avatarId) {
        if (avatarId < 0 || avatarId >= COUNT) {
            return DESCRIPTIONS[0];
        }
        return DESCRIPTIONS[avatarId];
    }

    @NonNull
    public static int[] allIds() {
        return new int[]{0, 1, 2, 3, 4, 5};
    }
}
