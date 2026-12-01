package gui;

import static guiapi.GuiCatalog.GUI_TEST;

public class GuiServerEndpoint {
    Object getServer(int ID) {
        if (ID == GUI_TEST) {
            return new ContainerGood();
        }
        return null;
    }

    static class ContainerGood {
    }
}
