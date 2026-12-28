package local.poyi.handnote;

final class StudyResult {
    final String message;
    final StudyCard card;
    final boolean duplicate;
    StudyResult(StudyCard card, boolean duplicate) {
        this.card=card; this.duplicate=duplicate;
        message=duplicate ? "这次操作已保存，没有重复提交" : "已保存到本机，等待同步";
    }
}
