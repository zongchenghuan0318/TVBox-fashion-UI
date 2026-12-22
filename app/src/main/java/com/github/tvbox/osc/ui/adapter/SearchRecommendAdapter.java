package com.github.tvbox.osc.ui.adapter;

import android.graphics.Outline;
import android.os.Build;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.util.PosterImageLoader;
import com.studio.osc.R;

import java.util.ArrayList;

public class SearchRecommendAdapter extends BaseQuickAdapter<Movie.Video, BaseViewHolder> {
    public SearchRecommendAdapter() {
        super(R.layout.item_search_recommend, new ArrayList<>());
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
        View container = helper.getView(R.id.flRecPosterContainer);
        applyRoundedClip(container);
        helper.setText(R.id.tvRecName, video.name == null ? "" : video.name);
        boolean hasNote = !TextUtils.isEmpty(video.note);
        helper.setGone(R.id.tvRecNote, hasNote);
        if (hasNote) {
            helper.setText(R.id.tvRecNote, video.note);
        }
        ImageView ivThumb = helper.getView(R.id.ivRecThumb);
        PosterImageLoader.bind(ivThumb, video.pic);
    }

    private static void applyRoundedClip(View container) {
        if (container == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        if (Boolean.TRUE.equals(container.getTag(R.id.flRecPosterContainer))) return;
        final float radius = container.getResources().getDimension(R.dimen.vs_8);
        container.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        container.setClipToOutline(true);
        container.setTag(R.id.flRecPosterContainer, Boolean.TRUE);
    }
}