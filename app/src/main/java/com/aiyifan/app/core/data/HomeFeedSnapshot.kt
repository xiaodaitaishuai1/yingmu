package com.aiyifan.app.core.data

import com.aiyifan.app.core.model.Category

/** 首页首屏快照：分类、该页所属分类与第一页卡片。不含片源、详情等会过期的数据。 */
data class HomeFeedSnapshot(
    val categories: List<Category>,
    /** 这份 page 属于哪个分类。缺失时无法判断内容与标签是否一致，调用方应放弃使用快照。 */
    val categoryId: String,
    val page: HomeVideoPage,
)
