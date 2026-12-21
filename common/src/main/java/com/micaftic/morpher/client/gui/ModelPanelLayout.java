package com.micaftic.morpher.client.gui;

/** Native logical geometry taken from the final handoff: 960x540 / 480x270. */
final class ModelPanelLayout {
    final int left,top,width,height,tabHeight,footerHeight,railWidth,contentLeft,contentTop,contentWidth,contentHeight,footerTop;
    final boolean verticalTabs=true;
    private ModelPanelLayout(int screenWidth,int screenHeight){
        boolean compact=screenWidth<560;
        int margin=compact?6:screenWidth<800?7:8;
        left=top=margin;width=Math.max(1,screenWidth-2*margin);height=Math.max(1,screenHeight-2*margin);
        railWidth=compact?28:screenWidth<800?30:36;tabHeight=0;footerHeight=24;
        contentLeft=margin+railWidth+8;contentTop=margin;
        contentWidth=Math.max(1,screenWidth-contentLeft-margin-4);
        footerTop=screenHeight-margin-footerHeight;contentHeight=footerTop-contentTop;
    }
    static ModelPanelLayout maid(int w, int h) {
        return new ModelPanelLayout(w, h, Math.min(38, Math.max(22, h / 14)));
    }

    private ModelPanelLayout(int w, int h, int header) {
        int inset = w >= 800 ? 12 : 6;
        width = Math.min(w - 12, Math.max(576, w * 848 / 1000));
        footerHeight = h >= 400 ? 44 : 30;
        int button = com.micaftic.morpher.core.gui.ResponsiveUiLayout.controlHeight(width-2*inset,h);
        int chrome = header + footerHeight + 32 + button + 6 + MAID_BOTTOM_GAP;
        int limit = h - 12;
        int preferred = Math.min(limit, Math.max(310,h*87/100));
        // Use the outer margins when they buy another complete row.
        int fit = ModelPickerLayout.cards(width-2*inset,limit-chrome).rows();
        int usual = ModelPickerLayout.cards(width-2*inset,preferred-chrome).rows();
        int target = chrome + fit*ModelPickerLayout.cardH(ModelPickerLayout.CARD_MIN_W+2)
                + (fit-1)*ModelPickerLayout.CARD_GAP + 1;
        height = fit > usual ? Math.min(limit,target) : preferred;
        left = (w - width) / 2;
        top = (h - height) / 2 + header;
        tabHeight = header;
        railWidth = 0;
        contentLeft = left + inset;
        contentWidth = width - inset * 2;
        contentTop = top;
        footerTop = (h + height) / 2 - footerHeight;
        contentHeight = footerTop - top;
    }

    static final int MAID_BOTTOM_GAP = 6;

    int maidListWidth(int gridHeight) {
        int available = contentWidth - 4;
        int minGrid = 4*ModelPickerLayout.CARD_MIN_W + 3*ModelPickerLayout.CARD_GAP;
        int preferred = Math.min(available-174,available*71/100);
        if (preferred < minGrid || contentHeight < 188) return contentWidth;
        var cards = ModelPickerLayout.cards(preferred,gridHeight);
        // Give unused horizontal space to the preview. On short viewports
        // expand the cards within the same column count when room permits.
        int cap = Math.min(available-154,(cards.cols()+1)*(ModelPickerLayout.CARD_MIN_W+ModelPickerLayout.CARD_GAP)-ModelPickerLayout.CARD_GAP-1);
        var expanded = ModelPickerLayout.cards(cap,gridHeight);
        return Math.max(minGrid,Math.min(expanded.blockW(),cards.rows()==1 ? cap : preferred));
    }

    static ModelPanelLayout create(int screenWidth,int screenHeight){return new ModelPanelLayout(screenWidth,screenHeight);}
}
