package com.github.tvbox.osc.ui.adapter;

import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.studio.osc.R;

import java.util.ArrayList;

public class SearchGuideWordAdapter extends BaseQuickAdapter<String, BaseViewHolder> {
    private static final int COLOR_RANK_1 = 0xFFFF6B6B;
    private static final int COLOR_RANK_2 = 0xFFFFA94D;
    private static final int COLOR_RANK_3 = 0xFFFACC15;
    private static final int COLOR_RANK_NORMAL = 0x80FFFFFF;

    public SearchGuideWordAdapter() {
        super(R.layout.item_search_guide_word, new ArrayList<>());
    }

    @Override
    protected void convert(BaseViewHolder helper, String item) {
        int rank = helper.getLayoutPosition() + 1;
        TextView tvRank = helper.getView(R.id.tvWordRank);
        tvRank.setText(String.valueOf(rank));
        if (rank == 1) {
            tvRank.setTextColor(COLOR_RANK_1);
        } else if (rank == 2) {
            tvRank.setTextColor(COLOR_RANK_2);
        } else if (rank == 3) {
            tvRank.setTextColor(COLOR_RANK_3);
        } else {
            tvRank.setTextColor(COLOR_RANK_NORMAL);
        }
        helper.setText(R.id.tvGuideWord, item == null ? "" : item);
    }
}