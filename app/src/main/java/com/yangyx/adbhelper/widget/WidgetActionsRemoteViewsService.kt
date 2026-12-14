package com.yangyx.adbhelper.widget

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.yangyx.adbhelper.R

/**
 * 为桌面小部件快捷操作区提供 2 列一行上下滚动支持的 RemoteViewsService。
 * 每行展示 2 个快捷操作，超过 4 个时在快捷操作区域内通过 ListView 上下滚动查看更多。
 */
class WidgetActionsRemoteViewsService : RemoteViewsService() {

    companion object {
        const val EXTRA_WIDGET_TYPE = "extra_widget_type"
        const val WIDGET_TYPE_2X2 = "2x2"
        const val WIDGET_TYPE_4X2 = "4x2"
    }

    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return WidgetActionsRemoteViewsFactory(applicationContext, intent)
    }
}

private class WidgetActionsRemoteViewsFactory(
    private val context: Context,
    intent: Intent
) : RemoteViewsService.RemoteViewsFactory {

    private val is2x2: Boolean =
        intent.getStringExtra(WidgetActionsRemoteViewsService.EXTRA_WIDGET_TYPE) ==
            WidgetActionsRemoteViewsService.WIDGET_TYPE_2X2

    private var rows: List<List<WidgetActionType>> = emptyList()

    override fun onCreate() {
        loadRows()
    }

    override fun onDataSetChanged() {
        loadRows()
    }

    override fun onDestroy() {
        rows = emptyList()
    }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        val currentRows = rows
        if (position !in currentRows.indices) {
            val layoutId = if (is2x2) R.layout.widget_action_row_2x2 else R.layout.widget_action_row_4x2
            return RemoteViews(context.packageName, layoutId)
        }

        val rowActions = currentRows[position]

        return if (is2x2) {
            build2x2RowViews(rowActions)
        } else {
            build4x2RowViews(rowActions)
        }
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = position.toLong()

    override fun hasStableIds(): Boolean = false

    private fun loadRows() {
        val actions = if (is2x2) {
            WidgetPreferences.get2x2Actions(context)
        } else {
            WidgetPreferences.get4x2Actions(context)
        }
        rows = actions.chunked(WidgetPreferences.COLUMNS_PER_ROW)
    }

    private fun build2x2RowViews(rowActions: List<WidgetActionType>): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_action_row_2x2)

        val slots = listOf(
            Triple(R.id.btn_row_action_1_2x2, R.id.iv_row_action_1_2x2, R.id.tv_row_action_1_2x2),
            Triple(R.id.btn_row_action_2_2x2, R.id.iv_row_action_2_2x2, R.id.tv_row_action_2_2x2)
        )

        for (i in 0 until WidgetPreferences.COLUMNS_PER_ROW) {
            val (btnId, ivId, tvId) = slots[i]
            val action = rowActions.getOrNull(i)
            if (action != null) {
                val visual = resolveWidgetActionVisual(action, is2x2 = true)
                views.setViewVisibility(btnId, View.VISIBLE)
                views.setImageViewResource(ivId, visual.iconResId)
                views.setTextViewText(tvId, visual.title)
                val fillInIntent = Intent().apply {
                    putExtra(WidgetActionReceiver.EXTRA_ACTION_ID, action.id)
                }
                views.setOnClickFillInIntent(btnId, fillInIntent)
            } else {
                views.setViewVisibility(btnId, View.INVISIBLE)
                views.setOnClickFillInIntent(btnId, Intent())
            }
        }

        return views
    }

    private fun build4x2RowViews(rowActions: List<WidgetActionType>): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_action_row_4x2)

        data class TileIds(val btnId: Int, val ivId: Int, val titleId: Int, val subtitleId: Int)
        val slots = listOf(
            TileIds(R.id.btn_row_tile_1, R.id.iv_row_tile_1, R.id.tv_row_tile_title_1, R.id.tv_row_tile_subtitle_1),
            TileIds(R.id.btn_row_tile_2, R.id.iv_row_tile_2, R.id.tv_row_tile_title_2, R.id.tv_row_tile_subtitle_2)
        )

        for (i in 0 until WidgetPreferences.COLUMNS_PER_ROW) {
            val slot = slots[i]
            val action = rowActions.getOrNull(i)
            if (action != null) {
                val visual = resolveWidgetActionVisual(action, is2x2 = false)
                views.setViewVisibility(slot.btnId, View.VISIBLE)
                views.setImageViewResource(slot.ivId, visual.iconResId)
                views.setTextViewText(slot.titleId, visual.title)
                views.setTextViewText(slot.subtitleId, visual.subtitle)
                val fillInIntent = Intent().apply {
                    putExtra(WidgetActionReceiver.EXTRA_ACTION_ID, action.id)
                }
                views.setOnClickFillInIntent(slot.btnId, fillInIntent)
            } else {
                views.setViewVisibility(slot.btnId, View.INVISIBLE)
                views.setOnClickFillInIntent(slot.btnId, Intent())
            }
        }

        return views
    }
}
