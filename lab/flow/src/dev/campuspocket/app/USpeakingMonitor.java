package dev.campuspocket.app;
class USpeakingMonitor {
    final CampusService service;
    String status;
    boolean finished;
    final java.util.List<String> events = new java.util.ArrayList<>();
    USpeakingMonitor(CampusService service) { this.service = service; }
    CampusService.Capture trainingCapture() { return service.capture(); }
    boolean trainingCapturePending() { return service.currentTime() < service.gapUntil; }
    void trainingEvent(String stage, String info) { events.add(android.os.SystemClock.clock + " " + stage + " " + info); }
    void trainingProgress(String notice) { status = notice; }
    void trainingFinished(USpeakingTraining run, String message) { status = message; finished = true; events.add("FINISH " + message); }
}
