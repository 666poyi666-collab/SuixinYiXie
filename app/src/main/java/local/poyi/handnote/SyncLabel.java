package local.poyi.handnote;

/** The strongest actionable signal wins. Never infer a remote receipt from local files. */
final class SyncLabel {
    final String text;
    final boolean alert,confirmed;
    private SyncLabel(String text,boolean alert,boolean confirmed){
        this.text=text;this.alert=alert;this.confirmed=confirmed;
    }
    private static SyncLabel issue(String text){return new SyncLabel(text,true,false);}
    static SyncLabel of(boolean directory,boolean pairing,int copies,boolean study,
                        boolean receiptError,boolean unlinked,int pending,boolean records){
        if(directory)return issue("目录不可读");
        if(pairing)return issue("讲义待核对");
        if(copies>0)return issue(copies+" 份副本待查");
        if(study)return issue("学习记录异常");
        if(receiptError)return issue("回执不可读");
        if(unlinked)return new SyncLabel("未接入回执",false,false);
        if(pending>0)return issue(pending+" 待确认");
        if(records)return new SyncLabel("电脑已收",false,true);
        return new SyncLabel("同步中心",false,false);
    }
}
