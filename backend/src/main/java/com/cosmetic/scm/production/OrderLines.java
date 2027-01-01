package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.domain.rules.BulkRule;
import com.cosmetic.scm.master.BomLine;
import com.cosmetic.scm.master.Item;

/**
 * 一张生产单每做 1 个单位要用哪些料。成品配方始终是完整的（和注册备案一致），分段委托的按工序从里面拆：
 * 配制料体只用原料，按重量折算；灌装和包装用料体加包材。发料、超耗、齐套、供料标准共用。
 */
public final class OrderLines {

    private OrderLines() {
    }

    /** product 是成品配方的行：没发料的按现行 BOM，发过料的按锁定的配方版本。 */
    public static List<BomLine> of(MfgOrder mo, List<BomLine> product, Map<Long, Item> items) {
        if (!mo.bulk() && !mo.filling()) {
            return product;
        }
        Item bulk = items.get(mo.getBulkItemId());
        Item fg = items.get(mo.getProductId());
        BigDecimal grams = BulkRule.grams(bulk.getUnit()).orElseThrow(() -> new BizException("半成品 " + bulk.getName() + " 的单位不是 kg 或 g"));
        if (fg.getNetG() == null) {
            throw new BizException(fg.getName() + " 没有填净含量（g），折算不出料体用量");
        }
        List<BomLine> out = new ArrayList<>();
        if (mo.filling()) {
            // 料体由品牌方发给灌装厂，要先检验放行
            out.add(line(1, bulk.getId(), BulkRule.bulkPerPiece(fg.getNetG(), grams), SupplyMode.BRAND));
        }
        for (BomLine l : product) {
            boolean raw = items.get(l.getItemId()).getItemType() == ItemType.RM;
            if (mo.bulk() && raw) {
                BomLine bl = line(l.getLineNo(), l.getItemId(), BulkRule.rawPerUnit(l.getQtyPer(), fg.getNetG(), grams), l.getSupplyMode());
                bl.setScrapPct(l.getScrapPct());
                out.add(bl);
            } else if (mo.filling() && !raw) {
                out.add(l);
            }
        }
        return out;
    }

    private static BomLine line(int no, Long itemId, BigDecimal qtyPer, SupplyMode mode) {
        BomLine l = new BomLine();
        l.setLineNo(no);
        l.setItemId(itemId);
        l.setQtyPer(qtyPer);
        l.setSupplyMode(mode);
        l.setScrapPct(BigDecimal.ZERO);
        return l;
    }
}
