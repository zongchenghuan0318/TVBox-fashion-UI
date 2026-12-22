package com.github.tvbox.osc.ui.adapter;

import android.graphics.Outline;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SiteBean;
import com.github.tvbox.osc.ui.activity.SearchActivity;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.PosterImageLoader;
import com.lcstudio.commonsurport.util.NullUtil;
import com.orhanobut.hawk.Hawk;
import com.studio.osc.R;

import java.util.ArrayList;

public class SearchResultAdapter extends BaseQuickAdapter<Movie.Video, BaseViewHolder> {
    private final boolean listView;

    public SearchResultAdapter() {
        this(Hawk.get(HawkConfig.SEARCH_VIEW, 1) == 0);
    }

    private SearchResultAdapter(boolean listView) {
        super(listView ? R.layout.item_search_lite : R.layout.item_search, new ArrayList<>());
        this.listView = listView;
    }

    public boolean isListView() {
        return listView;
    }

    @Override
    protected void convert(BaseViewHolder helper, Movie.Video video) {
        if (helper.itemView != null) {
            helper.itemView.animate().cancel();
            if (!helper.itemView.hasFocus()) {
                helper.itemView.setScaleX(1.0f);
                helper.itemView.setScaleY(1.0f);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    helper.itemView.setTranslationZ(0f);
                }
            }
        }
        if (video == null) return;
        SiteBean site = ApiConfig.getInstance().getSiteBean(video.sourceKey);
        String sourceName = site == null || NullUtil.isNull(site.getName()) ? "未知片源" : site.getName();
        boolean isDirectory = SearchActivity.isFolderItem(video) || SearchActivity.isAggregateItem(video);
        String siteLabel = isDirectory ? (sourceName + " · 目录") : sourceName;
        if (listView) {
            helper.setText(R.id.tvName, video.name == null ? "" : video.name);
            helper.setText(R.id.tvLiteSite, siteLabel);
            StringBuilder meta = new StringBuilder();
            if (!NullUtil.isNull(video.type)) {
                meta.append(video.type);
            }
            if (!NullUtil.isNull(video.note)) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(video.note);
            } else if (isDirectory) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append("聚合目录");
            }
            boolean hasMeta = meta.length() > 0;
            helper.setGone(R.id.tvLiteNote, hasMeta);
            if (hasMeta) {
                helper.setText(R.id.tvLiteNote, meta.toString());
            }
        } else {
            View posterContainer = helper.getView(R.id.flPosterContainer);
            applyRoundedPosterClip(posterContainer);
            helper.setText(R.id.tvName, video.name == null ? "" : video.name);
            helper.setText(R.id.tvSite, siteLabel);
            String noteText = (video.note != null && !video.note.isEmpty())
                    ? video.note : (isDirectory ? "聚合目录" : "");
            helper.setVisible(R.id.tvNote, !noteText.isEmpty());
            if (!noteText.isEmpty()) {
                helper.setText(R.id.tvNote, noteText);
            }
            ImageView ivThumb = helper.getView(R.id.ivThumb);
            PosterImageLoader.bind(ivThumb, video.pic);
        }
    }

    private static void applyRoundedPosterClip(View container) {
        if (container == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        if (Boolean.TRUE.equals(container.getTag(R.id.flPosterContainer))) return;
        final float radius = container.getResources().getDimension(R.dimen.vs_8);
        container.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        container.setClipToOutline(true);
        container.setTag(R.id.flPosterContainer, Boolean.TRUE);
    }
}