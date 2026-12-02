/*
 * Copyright (c) 2022 DuckDuckGo
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.duckduckgo.downloads.impl

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.duckduckgo.common.ui.menu.PopupMenu
import com.duckduckgo.common.ui.notifyme.NotifyMeView
import com.duckduckgo.common.ui.view.gone
import com.duckduckgo.common.ui.view.show
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.impl.DownloadViewItem.Empty
import com.duckduckgo.downloads.impl.DownloadViewItem.Header
import com.duckduckgo.downloads.impl.DownloadViewItem.Item
import com.duckduckgo.downloads.impl.DownloadViewItem.NotifyMe
import com.duckduckgo.downloads.impl.R.layout
import com.duckduckgo.downloads.impl.databinding.ViewItemDownloadsEmptyBinding
import com.duckduckgo.downloads.impl.databinding.ViewItemDownloadsHeaderBinding
import com.duckduckgo.downloads.impl.databinding.ViewItemDownloadsNotifyMeBinding
import com.duckduckgo.downloads.store.DownloadStatus.FAILED
import com.duckduckgo.downloads.store.DownloadStatus.FINISHED
import com.duckduckgo.downloads.store.DownloadStatus.PAUSED
import com.duckduckgo.downloads.store.DownloadStatus.RETRYING
import com.duckduckgo.downloads.store.DownloadStatus.STARTED
import com.duckduckgo.mobile.android.databinding.RowTwoLineItemBinding
import javax.inject.Inject
import com.duckduckgo.mobile.android.R as CommonR

class DownloadsAdapter @Inject constructor(
    private val subtitleFormatter: DownloadSubtitleFormatter,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val items = mutableListOf<DownloadViewItem>()
    private lateinit var downloadsItemListener: DownloadsItemListener

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_EMPTY -> EmptyViewHolder(binding = ViewItemDownloadsEmptyBinding.inflate(inflater, parent, false))
            VIEW_TYPE_HEADER -> HeaderViewHolder(binding = ViewItemDownloadsHeaderBinding.inflate(inflater, parent, false))
            VIEW_TYPE_ITEM -> ItemViewHolder(
                layoutInflater = inflater,
                binding = RowTwoLineItemBinding.inflate(inflater, parent, false),
                listener = downloadsItemListener,
                formatter = subtitleFormatter,
            )

            VIEW_TYPE_NOTIFY_ME -> NotifyMeViewHolder(
                binding = ViewItemDownloadsNotifyMeBinding.inflate(inflater, parent, false),
                listener = downloadsItemListener,
            )

            else -> throw IllegalArgumentException()
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
    ) {
        when (getItemViewType(position)) {
            VIEW_TYPE_EMPTY -> (holder as EmptyViewHolder)
            VIEW_TYPE_HEADER -> (holder as HeaderViewHolder).bind(items[position] as Header)
            VIEW_TYPE_ITEM -> (holder as ItemViewHolder).bind(items[position] as Item)
            VIEW_TYPE_NOTIFY_ME -> (holder as NotifyMeViewHolder)
        }
    }

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is Empty -> VIEW_TYPE_EMPTY
            is Header -> VIEW_TYPE_HEADER
            is Item -> VIEW_TYPE_ITEM
            is NotifyMe -> VIEW_TYPE_NOTIFY_ME
        }
    }

    override fun getItemCount(): Int = items.size

    fun updateData(list: List<DownloadViewItem>) {
        val diffCallback = DiffCallback(old = this.items, new = list)
        val diffResult = DiffUtil.calculateDiff(diffCallback)

        this.items.clear().also { this.items.addAll(list) }
        diffResult.dispatchUpdatesTo(this)
    }

    fun setListener(listener: DownloadsItemListener) {
        this.downloadsItemListener = listener
    }

    class EmptyViewHolder(val binding: ViewItemDownloadsEmptyBinding) :
        RecyclerView.ViewHolder(binding.root)

    class HeaderViewHolder(val binding: ViewItemDownloadsHeaderBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: Header) {
            binding.downloadsHeaderTextView.primaryText = item.text
        }
    }

    class ItemViewHolder(
        val layoutInflater: LayoutInflater,
        val binding: RowTwoLineItemBinding,
        val listener: DownloadsItemListener,
        val formatter: DownloadSubtitleFormatter,
    ) :
        RecyclerView.ViewHolder(binding.root) {

        private val context: Context = binding.root.context

        fun bind(item: Item) {
            val twoListItem = binding.root
            twoListItem.setLeadingIconContentDescription(
                context.getString(
                    R.string.downloadsMoreOptionsContentDescription,
                    item.downloadItem.fileName,
                ),
            )
            twoListItem.setPrimaryText(item.downloadItem.fileName)
            twoListItem.setSecondaryText(formatter.format(context, item))
            ViewCompat.setStateDescription(twoListItem, if (item.selected) context.getString(R.string.downloadsStateSelected) else null)
            twoListItem.setLeadingIconResource(if (item.selected) CommonR.drawable.ic_check_blue_round_24 else item.downloadItem.typeIcon())
            twoListItem.setClickListener { listener.onItemClicked(item.downloadItem) }
            twoListItem.setLongClickListener { listener.onItemLongClicked(item.downloadItem) }
            twoListItem.setTrailingIconResource(CommonR.drawable.ic_menu_vertical_24)
            twoListItem.setTrailingIconClickListener { view ->
                showPopupMenu(view, item)
            }
        }

        private fun DownloadItem.typeIcon(): Int = when (DownloadFileType.of(fileName)) {
            DownloadFileType.IMAGE -> CommonR.drawable.ic_image_24
            DownloadFileType.VIDEO -> CommonR.drawable.ic_video_24
            else -> R.drawable.ic_document_24
        }

        private fun showPopupMenu(
            anchor: View,
            item: Item,
        ) {
            val popupMenu = PopupMenu(
                layoutInflater,
                layout.popup_window_download_item_menu,
            )
            val view = popupMenu.contentView
            val download = item.downloadItem
            val status = download.downloadStatus
            val resumable = download.url != null

            fun bind(id: Int, visible: Boolean, onClick: () -> Unit) {
                val itemView = view.findViewById<View>(id)
                if (visible) itemView.show() else itemView.gone()
                popupMenu.onMenuItemClicked(itemView, onClick)
            }

            bind(R.id.pause, (status == STARTED || status == RETRYING) && resumable) { listener.onPauseItemClicked(download) }
            bind(R.id.resume, status == PAUSED && resumable) { listener.onResumeItemClicked(download) }
            bind(R.id.retry, (status == FAILED || status == RETRYING) && resumable) { listener.onResumeItemClicked(download) }
            bind(R.id.share, status == FINISHED) { listener.onShareItemClicked(download) }
            bind(R.id.delete, status == FINISHED) { listener.onDeleteItemClicked(download) }
            bind(R.id.cancel, status != FINISHED) { listener.onCancelItemClicked(download) }

            popupMenu.show(binding.root, anchor)
        }
    }

    class NotifyMeViewHolder(
        val binding: ViewItemDownloadsNotifyMeBinding,
        val listener: DownloadsItemListener,
    ) :
        RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnVisibilityChange(
                object : NotifyMeView.OnVisibilityChangedListener {
                    override fun onVisibilityChange(
                        v: View?,
                        isVisible: Boolean,
                    ) {
                        listener.onItemVisibilityChanged(isVisible)
                    }
                },
            )
        }
    }

    class DiffCallback(
        private val old: List<DownloadViewItem>,
        private val new: List<DownloadViewItem>,
    ) : DiffUtil.Callback() {

        override fun areItemsTheSame(
            oldItemPosition: Int,
            newItemPosition: Int,
        ): Boolean {
            val oldItem = old[oldItemPosition]
            val newItem = new[newItemPosition]
            // A row whose progress changed is still the same row, otherwise every update would animate it out and in.
            return if (oldItem is Item && newItem is Item) {
                oldItem.downloadItem.downloadId == newItem.downloadItem.downloadId
            } else {
                oldItem == newItem
            }
        }

        override fun getOldListSize(): Int {
            return old.size
        }

        override fun getNewListSize(): Int {
            return new.size
        }

        override fun areContentsTheSame(
            oldItemPosition: Int,
            newItemPosition: Int,
        ): Boolean {
            return old[oldItemPosition] == new[newItemPosition]
        }
    }

    companion object {
        const val VIEW_TYPE_EMPTY = 0
        const val VIEW_TYPE_HEADER = 1
        const val VIEW_TYPE_ITEM = 2
        const val VIEW_TYPE_NOTIFY_ME = 3
    }
}
