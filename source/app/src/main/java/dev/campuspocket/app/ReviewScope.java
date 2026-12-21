package dev.campuspocket.app;

/** 只有本轮已建立关联的材料才能作为本轮作答展示。旧版数据按报告题型做兼容检查。 */
final class ReviewScope {
    static boolean matches(String report,String material,boolean linked) {
        if(!linked || material.trim().isEmpty()) return false;
        if(report.contains("While-listening")) return material.startsWith("听力材料");
        if(report.contains("While-watching")) return material.startsWith("视听原文");
        return true;
    }
}
