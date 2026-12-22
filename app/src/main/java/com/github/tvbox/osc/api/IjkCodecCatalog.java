package com.github.tvbox.osc.api;

import com.github.tvbox.osc.bean.IJKCode;
import com.github.tvbox.osc.util.HawkConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * IJK 硬解/软解默认参数目录与查找逻辑。
 * 从 ApiConfig 拆出，保持 ApiConfig 原方法转发以兼容现有调用方。
 */
final class IjkCodecCatalog {
    private IjkCodecCatalog() {
    }

    static IJKCode createHardwareCodec() {
        IJKCode hardCodec = new IJKCode();
        hardCodec.setName(HawkConfig.IJK_CODEC_DEFAULT);
        LinkedHashMap<String, String> hardOpt = new LinkedHashMap<>();
        hardOpt.put("4|mediacodec", "1");
        hardOpt.put("4|mediacodec-auto-rotate", "1");
        hardOpt.put("4|mediacodec-handle-resolution-change", "1");
        hardOpt.put("4|mediacodec-hevc", "1");
        hardOpt.put("4|framedrop", "1");
        hardOpt.put("4|packet-buffering", "1");
        hardOpt.put("4|first-high-water-mark-ms", "1200");
        hardOpt.put("4|next-high-water-mark-ms", "2500");
        hardOpt.put("4|last-high-water-mark-ms", "300000");  // 点播最多向前预读 5 分钟
        hardOpt.put("4|max-buffer-size", "100663296");       // 96MB 内存水库
        hardOpt.put("4|accurate-seek-timeout", "300");
        hardOpt.put("1|fflags", "fastseek");
        hardOpt.put("1|dns_cache_clear", "1");
        hardOpt.put("1|reconnect", "1");
        hardCodec.setOption(hardOpt);
        return hardCodec;
    }

    static List<IJKCode> getDefaultIjkCodes(String selectedName) {
        List<IJKCode> list = new ArrayList<>();
        IJKCode hardCodec = createHardwareCodec();

        IJKCode softCodec = new IJKCode();
        softCodec.setName("软解码");
        LinkedHashMap<String, String> softOpt = new LinkedHashMap<>();
        softOpt.put("4|mediacodec", "0");
        softOpt.put("4|framedrop", "1");
        softOpt.put("4|packet-buffering", "1");
        softOpt.put("4|first-high-water-mark-ms", "1200");
        softOpt.put("4|next-high-water-mark-ms", "2500");
        softOpt.put("4|last-high-water-mark-ms", "300000");  // 点播最多向前预读 5 分钟
        softOpt.put("4|max-buffer-size", "100663296");       // 96MB 内存水库
        softOpt.put("4|accurate-seek-timeout", "300");
        softOpt.put("1|fflags", "fastseek");
        softOpt.put("1|dns_cache_clear", "1");
        softOpt.put("1|reconnect", "1");
        softCodec.setOption(softOpt);

        if (!"软解码".equals(selectedName)) {
            hardCodec.selected(true);
            softCodec.selected(false);
        } else {
            softCodec.selected(true);
            hardCodec.selected(false);
        }
        list.add(hardCodec);
        list.add(softCodec);
        return list;
    }

    static IJKCode findCodec(List<IJKCode> codes, String name) {
        for (IJKCode code : codes) {
            if (code != null && code.getName() != null && code.getName().equals(name)) {
                if (HawkConfig.IJK_CODEC_DEFAULT.equals(name) && (code.getOption() == null
                        || !"1".equals(code.getOption().get("4|mediacodec")))) {
                    return createHardwareCodec();
                }
                return code;
            }
        }
        if (HawkConfig.IJK_CODEC_DEFAULT.equals(name)) return createHardwareCodec();
        return codes.isEmpty() ? new IJKCode() : codes.get(0);
    }
}