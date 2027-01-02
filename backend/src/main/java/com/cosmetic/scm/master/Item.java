package com.cosmetic.scm.master;

import java.math.BigDecimal;

import com.cosmetic.scm.domain.ItemType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "item")
@Getter
@Setter
@NoArgsConstructor
public class Item {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String code;

    private String name;

    @Enumerated(EnumType.STRING)
    private ItemType itemType;

    private String unit;

    private String inci;

    /** CAS 号，保存时校验格式和校验位。法规目录可以按它对照。 */
    @Column(name = "cas_no")
    private String casNo;

    private BigDecimal limitPct;

    private boolean banned;

    private Integer shelfMonths;

    private String filingNo;

    @Column(name = "net_g") // 默认命名策略会映射成 netg
    private BigDecimal netG;

    /** 标签上标注的净含量，如“30mL”；不填时销售记录按净含量（g）写。 */
    @Column(name = "net_label")
    private String netLabel;

    /** 标准成本：元 / 物料单位 */
    private BigDecimal stdCost;

    /** 成品指导价：元 / 件 */
    private BigDecimal listPrice;

    private boolean active = true;

    /** 成品属于眼部护肤类：受托方许可项目要标注具备相应生产条件（检查要点委托生产版第 2 项）。 */
    private boolean eyeCare;

    /** 成品属于儿童护肤类：同上。 */
    private boolean childCare;

    /** 同一产品的主规格；自己就是主规格或只有一个规格的为空。只由“产品和规格”改，修改物料时不写回，免得盖掉同时发生的关联。 */
    @Column(insertable = false, updatable = false)
    private Long mainItemId;

    /** 半成品（料体）属于哪个成品的主规格，新增后不能改；其他类型为空。 */
    private Long bulkOfItemId;

    /** 半成品配制后多少天内要灌装完，由质量部定。 */
    private Integer shelfDays;

    /** 半成品使用期限的依据，如验证报告编号。 */
    private String shelfBasis;

    /** 产品 5 维分类编码（功效宣称-作用部位-产品剂型-使用人群-使用方法，按《化妆品分类规则和分类目录》）。 */
    @Column(name = "category_code")
    private String categoryCode;

    /** 使用方法：RINSE_OFF 淋洗类 / LEAVE_ON 驻留类。 */
    @Column(name = "usage_method")
    private String usageMethod;

    /** 产品 pH 范围下限与上限（用于自动提示 pH ≤ 3.5 的驻留类人体安全性试验）。 */
    @Column(name = "ph_min")
    private BigDecimal phMin;

    @Column(name = "ph_max")
    private BigDecimal phMax;

    /** 原料在《已使用化妆品原料目录》中的标准中文名称（全成分表草稿优先使用）。 */
    @Column(name = "std_cn_name")
    private String stdCnName;

    /** 物料安全库存（主要用于原包材 MRP 净需求兜底），默认 0。 */
    @Column(name = "safety_stock")
    private BigDecimal safetyStock = BigDecimal.ZERO;

    /** 到货或完工后的标准质量检验/放行周期（天），默认 0。 */
    @Column(name = "qc_lead_days")
    private int qcLeadDays = 0;

    /** 注册备案、合规资料、执行的标准登记在哪个成品上：有主规格的看主规格，半成品看它所属的成品。 */
    public Long productItemId() {
        return bulkOfItemId != null ? bulkOfItemId : mainItemId == null ? id : mainItemId;
    }
}
