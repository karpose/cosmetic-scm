package com.cosmetic.scm.production;

/** 跨模块创建生产单，沿用单张建单的业务校验和事务。 */
public interface ProductionOrderCreator {
    ProductionService.MoView create(ProductionService.CreateMoReq req);
}
