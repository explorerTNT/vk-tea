package com.vktea.msg.info;

import android.content.Context;

/**
 * Белые карточки на сером фоне для классической темы. Строки помечают себя флагами
 * TOP и BOTTOM: между карточками остаётся зазор, внутри карточки строки склеены.
 */
final class ChatCardDecoration extends com.vktea.ui.CardListDecoration {
    interface Blocks extends com.vktea.ui.CardListDecoration.Blocks { }

    ChatCardDecoration(Blocks blocks, Context context) {
        super(blocks, context);
    }
}
