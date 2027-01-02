package com.cosmetic.scm.purchase;

/** 跨模块创建采购单，沿用单张建单的业务校验和事务。 */
public interface PurchaseOrderCreator {
    PurchaseService.PoView create(PurchaseService.CreatePoReq req);
}
