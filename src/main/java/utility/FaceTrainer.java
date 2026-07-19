package utility;

import service.FaceService;

public class FaceTrainer {

    public static boolean trainModel() {
        return FaceService.getInstance().trainModel();
    }
}