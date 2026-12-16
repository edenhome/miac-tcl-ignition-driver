package com.miac.tcl.gateway;

import com.inductiveautomation.ignition.gateway.opcua.server.api.Device;
import com.inductiveautomation.ignition.gateway.opcua.server.api.DeviceContext;
import com.inductiveautomation.ignition.gateway.secrets.Secret;
import com.miac.tcl.core.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.milo.opcua.sdk.core.AccessLevel;
import org.eclipse.milo.opcua.sdk.core.Reference;
import org.eclipse.milo.opcua.sdk.server.ManagedAddressSpaceWithLifecycle;
import org.eclipse.milo.opcua.sdk.server.items.DataItem;
import org.eclipse.milo.opcua.sdk.server.items.MonitoredItem;
import org.eclipse.milo.opcua.sdk.server.nodes.UaFolderNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilter;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilterContext;
import org.eclipse.milo.opcua.sdk.server.util.SubscriptionModel;
import org.eclipse.milo.opcua.stack.core.*;
import org.eclipse.milo.opcua.stack.core.types.builtin.*;

/** Nonblocking UA access to cached TCL state. Network work runs off UA threads. */
public final class TclDevice extends ManagedAddressSpaceWithLifecycle implements Device {
    private final DeviceContext context;
    private final TclDeviceConfig.General settings;
    private final SharedAccounts accounts;
    private final SubscriptionModel subscriptions;
    private final Map<String, UaVariableNode> nodes = new ConcurrentHashMap<>();
    private final AtomicBoolean pending = new AtomicBoolean();
    private final ScheduledExecutorService executor;
    private volatile String status = "Starting";
    private volatile boolean stopped;
    private volatile SharedAccounts.Lease lease;
    private Secret<?> password;

    public TclDevice(DeviceContext context, TclDeviceConfig config, SharedAccounts accounts) {
        super(context.getServer());
        this.context = context; this.settings = config.general(); this.accounts = accounts;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "miac-tcl-" + context.getName()); thread.setDaemon(true); return thread;
        });
        subscriptions = new SubscriptionModel(context.getServer(), this);
        getLifecycleManager().addLifecycle(subscriptions);
        getLifecycleManager().addStartupTask(this::startDevice);
        getLifecycleManager().addShutdownTask(this::stopDevice);
    }
    @Override public String getStatus() { return status; }
    private void startDevice() {
        password = Secret.create(context.getGatewayContext(), settings.password());
        var folder = new UaFolderNode(getNodeContext(), context.nodeId(context.getName()),
                context.qualifiedName("[" + context.getName() + "]"), new LocalizedText("[" + context.getName() + "]"));
        getNodeManager().addNode(folder);
        folder.addReference(new Reference(folder.getNodeId(), NodeIds.Organizes, context.getRootNodeId().expanded(), Reference.Direction.INVERSE));
        add(folder, "DeviceId", OpcUaDataType.String, false);
        add(folder, "DeviceName", OpcUaDataType.String, false);
        add(folder, "Online", OpcUaDataType.Boolean, false);
        add(folder, "CloudConnected", OpcUaDataType.Boolean, false);
        add(folder, "Power", OpcUaDataType.Boolean, true);
        add(folder, "Setpoint", OpcUaDataType.Double, true);
        add(folder, "RoomTemperature", OpcUaDataType.Double, false);
        add(folder, "LastCloudRead", OpcUaDataType.DateTime, false);
        add(folder, "PowerLastChanged", OpcUaDataType.DateTime, false);
        add(folder, "SetpointLastChanged", OpcUaDataType.DateTime, false);
        add(folder, "TemperatureLastChanged", OpcUaDataType.DateTime, false);
        add(folder, "FaultCodes", OpcUaDataType.String, false);
        add(folder, "CommandPending", OpcUaDataType.Boolean, false);
        add(folder, "LastCommandResult", OpcUaDataType.String, false);
        put("DeviceId", settings.deviceId(), StatusCodes.Good, null);
        put("CommandPending", false, StatusCodes.Good, null);
        put("LastCommandResult", "No command", StatusCodes.Good, null);
        onDataItemsCreated(context.getSubscriptionModel().getDataItems(context.getName()));
        executor.scheduleWithFixedDelay(this::poll, 0, Math.max(10, settings.pollSeconds()), TimeUnit.SECONDS);
    }
    private void add(UaFolderNode folder, String name, OpcUaDataType type, boolean writable) {
        Set<AccessLevel> access = writable ? AccessLevel.READ_WRITE : AccessLevel.READ_ONLY;
        UaVariableNode node = UaVariableNode.build(getNodeContext(), builder -> builder
                .setNodeId(context.nodeId(name)).setBrowseName(context.qualifiedName(name)).setDisplayName(new LocalizedText(name))
                .setDataType(type.getNodeId()).setTypeDefinition(NodeIds.BaseDataVariableType)
                .setAccessLevel(access).setUserAccessLevel(access).build());
        node.setValue(new DataValue(StatusCodes.Bad_WaitingForInitialData));
        if (writable) node.getFilterChain().addLast(new AttributeFilter() {
            @Override public void writeAttribute(AttributeFilterContext ctx, AttributeId attribute, Object value) throws UaException {
                if (attribute != AttributeId.Value) { ctx.writeAttribute(attribute, value); return; }
                if (!(value instanceof DataValue data)) throw new UaException(StatusCodes.Bad_TypeMismatch);
                enqueue(name, data.getValue().getValue());
                // Leave the cached value alone. A subsequent device report updates it.
            }
        });
        nodes.put(name, node); getNodeManager().addNode(node); folder.addOrganizes(node);
    }
    private TclCloudClient client() {
        if (stopped) throw new TclException("Device is stopped");
        if (lease == null) lease = accounts.acquire(settings.username(), () -> {
            try (var clear = password.getPlaintext()) { return clear.getAsString().toCharArray(); }
            catch (Exception e) { throw new TclException("Gateway could not read the configured password secret"); }
        });
        if (stopped) { lease.close(); throw new TclException("Device is stopped"); }
        return lease.client();
    }
    private void poll() {
        if (stopped) return;
        try { apply(client().read(settings.deviceId())); }
        catch (RuntimeException e) { failure(e); }
    }
    private void apply(DeviceSnapshot snapshot) {
        if (stopped) return;
        long quality = snapshot.online() ? StatusCodes.Good : StatusCodes.Uncertain_LastUsableValue;
        put("CloudConnected", true, StatusCodes.Good, null);
        put("Online", snapshot.online(), StatusCodes.Good, null);
        put("DeviceName", snapshot.name(), StatusCodes.Good, null);
        put("Power", snapshot.number("powerSwitch") == null ? null : snapshot.power(), quality, snapshot.changedAt("powerSwitch"));
        put("Setpoint", snapshot.celsius("targetTemperature"), quality, snapshot.changedAt("targetTemperature"));
        put("RoomTemperature", snapshot.celsius("currentTemperature"), quality, snapshot.changedAt("currentTemperature"));
        put("LastCloudRead", new DateTime(snapshot.fetchedAt()), StatusCodes.Good, null);
        putTime("PowerLastChanged", snapshot.changedAt("powerSwitch"));
        putTime("SetpointLastChanged", snapshot.changedAt("targetTemperature"));
        putTime("TemperatureLastChanged", snapshot.changedAt("currentTemperature"));
        Object faults = snapshot.value("errorCode");
        put("FaultCodes", faults == null ? null : faults.toString(), quality, null);
        status = snapshot.online() ? "Connected" : "Cloud connected; aircon offline";
    }
    private void putTime(String name, Instant timestamp) {
        put(name, timestamp == null ? null : new DateTime(timestamp), StatusCodes.Good, null);
    }
    private void put(String name, Object value, long quality, Instant sourceTime) {
        UaVariableNode node = nodes.get(name);
        if (node != null) node.setValue(new DataValue(new Variant(value), new StatusCode(value == null ? StatusCodes.Bad_NoData : quality),
                sourceTime == null ? DateTime.now() : new DateTime(sourceTime), DateTime.now()));
    }
    private void failure(RuntimeException error) {
        status = error instanceof TclException ? error.getMessage() : "TCL request failed";
        put("CloudConnected", false, StatusCodes.Good, null);
        for (String name : List.of("Power", "Setpoint", "RoomTemperature", "Online", "FaultCodes")) {
            UaVariableNode node = nodes.get(name);
            if (node != null) node.setValue(node.getValue().withStatus(new StatusCode(StatusCodes.Bad_CommunicationError)));
        }
    }
    private void enqueue(String tag, Object value) throws UaException {
        if (stopped) throw new UaException(StatusCodes.Bad_Shutdown);
        if (tag.equals("Power") && !(value instanceof Boolean)) throw new UaException(StatusCodes.Bad_TypeMismatch);
        if (tag.equals("Setpoint")) {
            if (!(value instanceof Number number)) throw new UaException(StatusCodes.Bad_TypeMismatch);
            double degrees = number.doubleValue();
            if (!Double.isFinite(degrees) || degrees != Math.rint(degrees) || degrees < 16 || degrees > 31)
                throw new UaException(StatusCodes.Bad_OutOfRange);
        }
        if (!pending.compareAndSet(false, true)) throw new UaException(StatusCodes.Bad_TooManyOperations);
        put("CommandPending", true, StatusCodes.Good, null);
        put("LastCommandResult", "Queued", StatusCodes.Good, null);
        try { executor.execute(() -> command(tag, value)); }
        catch (RejectedExecutionException e) { pending.set(false); put("CommandPending", false, StatusCodes.Good, null); throw new UaException(StatusCodes.Bad_Shutdown); }
    }
    private void command(String tag, Object requested) {
        try {
            DeviceSnapshot before = client().read(settings.deviceId());
            if (!before.online()) throw new TclException("Aircon is offline; no command sent");
            put("LastCommandResult", "Sending", StatusCodes.Good, null);
            if (tag.equals("Power")) client().requestPower(settings.deviceId(), (Boolean) requested);
            else client().requestSetpoint(settings.deviceId(), ((Number) requested).doubleValue());
            put("LastCommandResult", "Sent; awaiting device report", StatusCodes.Good, null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!stopped && System.nanoTime() < deadline) {
                TimeUnit.SECONDS.sleep(2);
                DeviceSnapshot report = client().read(settings.deviceId()); apply(report);
                boolean matches = tag.equals("Power") ? report.number("powerSwitch") != null && report.power() == (Boolean) requested
                        : report.celsius("targetTemperature") != null && Math.abs(report.celsius("targetTemperature") - ((Number) requested).doubleValue()) < 0.3;
                if (matches) { put("LastCommandResult", "Confirmed by device report", StatusCodes.Good, null); return; }
            }
            put("LastCommandResult", "Unconfirmed: no matching device report within 30 seconds", StatusCodes.Good, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); put("LastCommandResult", "Interrupted; outcome unconfirmed", StatusCodes.Good, null);
        } catch (RuntimeException e) {
            put("LastCommandResult", (e instanceof TclException ? e.getMessage() : "Command failed") + "; outcome unconfirmed", StatusCodes.Good, null);
        } finally {
            pending.set(false); put("CommandPending", false, StatusCodes.Good, null);
        }
    }
    private void stopDevice() {
        stopped = true; status = "Stopped"; executor.shutdownNow();
        // Session leases are closed on the worker to avoid blocking a Gateway lifecycle thread on HTTPS.
        SharedAccounts.Lease active = lease;
        if (active != null) CompletableFuture.runAsync(active::close);
        nodes.values().forEach(node -> node.setValue(node.getValue().withStatus(new StatusCode(StatusCodes.Bad_Shutdown))));
    }
    @Override public void onDataItemsCreated(List<DataItem> items) { subscriptions.onDataItemsCreated(items); }
    @Override public void onDataItemsModified(List<DataItem> items) { subscriptions.onDataItemsModified(items); }
    @Override public void onDataItemsDeleted(List<DataItem> items) { subscriptions.onDataItemsDeleted(items); }
    @Override public void onMonitoringModeChanged(List<MonitoredItem> items) { subscriptions.onMonitoringModeChanged(items); }
}
