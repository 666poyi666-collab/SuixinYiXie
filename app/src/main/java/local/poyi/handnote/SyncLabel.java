package local.poyi.handnote;

/** The strongest actionable signal wins. Never infer a remote receipt from local files. */
final class SyncLabel {
    final String text;
    final boolean alert,confirmed;
    private SyncLabel(String text,boolean alert,boolean confirmed){
        this.text=text;this.alert=alert;this.confirmed=confirmed;
    }
    private static SyncLabel issue(String text){return new SyncLabel(text,true,false);}
    static SyncLabel recent(ReceiptBook book,int tasks){
        if(book.different()>0)return issue(book.different()+" 份版本待查");
        if(book.pending()>0)return new SyncLabel(book.pending()+" 份等电脑",false,false);
        if(tasks>0)return new SyncLabel(tasks+" 条待收件",false,false);
        if(book.aligned()>0)return new SyncLabel("已核实",false,true);
        if(!book.records.isEmpty())return new SyncLabel("电脑已收",false,true);
        return new SyncLabel("同步中心",false,false);
    }
    static SyncLabel of(boolean directory,boolean pairing,int copies,boolean study,
                        boolean receiptError,boolean unlinked,ReceiptBook book,int tasks){
        if(directory)return issue("目录不可读");
        if(pairing)return issue("讲义待核对");
        if(copies>0)return issue(copies+" 份副本待查");
        if(study)return issue("学习记录异常");
        if(receiptError)return issue("回执不可读");
        if(unlinked)return new SyncLabel("未接入回执",false,false);
        return recent(book==null?new ReceiptBook():book,tasks);
    }
}
