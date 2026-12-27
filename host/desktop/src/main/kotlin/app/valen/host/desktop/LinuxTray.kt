/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.awt.image.BufferedImage
import java.nio.ByteBuffer

private const val WATCHER = "org.kde.StatusNotifierWatcher"
private const val ITEM = "/StatusNotifierItem"
private const val MENU = "/Menu"

enum class TrayCommand(val label: String) {
    Show("Show Valen"), MiniPlayer("Mini player"), Previous("Previous"), Toggle("Play / Pause"), Next("Next"), Quit("Quit Valen")
}

@DBusInterfaceName(WATCHER)
internal interface TrayWatcher : DBusInterface {
    fun RegisterStatusNotifierItem(service: String)
    class StatusNotifierHostRegistered(path: String) : DBusSignal(path)
    class StatusNotifierHostUnregistered(path: String) : DBusSignal(path)
}

@DBusInterfaceName("org.kde.StatusNotifierItem")
internal interface TrayItem : DBusInterface {
    fun Activate(x: Int, y: Int)
    fun SecondaryActivate(x: Int, y: Int)
    fun ContextMenu(x: Int, y: Int)
}

internal class Pixmap(@field:Position(0) val width: Int, @field:Position(1) val height: Int,
                      @field:Position(2) val bytes: ByteArray) : Struct()

internal class MenuNode(@field:Position(0) val id: Int,
                        @field:Position(1) val properties: Map<String, Variant<*>>,
                        @field:Position(2) val children: List<Variant<*>>) : Struct()

internal class LayoutReply<A, B>(@field:Position(0) val revision: A, @field:Position(1) val root: B) : Tuple()

@DBusInterfaceName("com.canonical.dbusmenu")
internal interface TrayMenu : DBusInterface {
    fun GetLayout(parent: Int, depth: Int, names: List<String>): LayoutReply<UInt32, MenuNode>
    fun AboutToShow(id: Int): Boolean
    fun Event(id: Int, event: String, data: Variant<*>, timestamp: UInt32)
}

internal abstract class ReadOnlyTray(private val path: String, private val values: Map<String, Variant<*>>) : Properties {
    override fun getObjectPath() = path
    override fun GetAll(name: String) = values
    @Suppress("UNCHECKED_CAST")
    override fun <A> Get(name: String, key: String): A = values.getValue(key) as A
    override fun <A> Set(name: String, key: String, value: A): Unit = throw UnsupportedOperationException(key)
}

internal class Menu(private val command: (TrayCommand) -> Unit) : TrayMenu, ReadOnlyTray(MENU, mapOf(
    "Version" to Variant(UInt32(3)), "Status" to Variant("normal"), "TextDirection" to Variant("ltr"),
)) {
    override fun AboutToShow(id: Int) = false
    override fun Event(id: Int, event: String, data: Variant<*>, timestamp: UInt32) {
        if (event == "clicked") TrayCommand.entries.getOrNull(id - 1)?.let(command)
    }
    override fun GetLayout(parent: Int, depth: Int, names: List<String>): LayoutReply<UInt32, MenuNode> {
        fun leaf(id: Int) = MenuNode(id, mapOf("label" to Variant(TrayCommand.entries[id - 1].label)), emptyList())
        val root = if (parent != 0) leaf(parent) else MenuNode(0, mapOf("children-display" to Variant("submenu")),
            if (depth == 0) emptyList() else TrayCommand.entries.map { Variant(leaf(it.ordinal + 1), "(ia{sv}av)") })
        return LayoutReply(UInt32(1), root)
    }
}

// Supply pixels too: a development build or AppImage may have no icon in the host's theme.
private fun pixmap(image: BufferedImage): Pixmap {
    val side = 64
    val scaled = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB)
    val g = scaled.createGraphics()
    try {
        g.drawImage(image.getScaledInstance(side, side, java.awt.Image.SCALE_SMOOTH), 0, 0, null)
    } finally { g.dispose() }
    val bytes = ByteBuffer.allocate(side * side * 4)
    scaled.getRGB(0, 0, side, side, null, 0, side).forEach { bytes.putInt(it) }
    return Pixmap(side, side, bytes.array())
}

internal class Item(image: BufferedImage, private val command: (TrayCommand) -> Unit) : TrayItem, ReadOnlyTray(ITEM, mapOf(
    "Category" to Variant("ApplicationStatus"), "Id" to Variant("valen"), "Title" to Variant("Valen"),
    "Status" to Variant("Active"), "IconName" to Variant(""), "IconPixmap" to Variant(listOf(pixmap(image)), "a(iiay)"),
    "Menu" to Variant(DBusPath(MENU)), "ItemIsMenu" to Variant(false),
)) {
    override fun Activate(x: Int, y: Int) = command(TrayCommand.Show)
    override fun SecondaryActivate(x: Int, y: Int) = command(TrayCommand.Toggle)
    override fun ContextMenu(x: Int, y: Int) = Unit // The host displays /Menu.
}

/** A dedicated bus connection: disconnecting removes the item without disturbing MPRIS. */
class LinuxTray(private val scope: CoroutineScope, private val available: (Boolean) -> Unit) : AutoCloseable {
    private val bus = DBusConnectionBuilder.forSessionBus().withShared(false).build()
    private var closed = false
    private var registered = false

    fun start(image: BufferedImage, command: (TrayCommand) -> Unit) {
        bus.exportObject(ITEM, Item(image, command))
        bus.exportObject(MENU, Menu(command))
        bus.addSigHandler(DBus.NameOwnerChanged::class.java) {
            if (it.name == WATCHER) scope.launch(Dispatchers.IO) { refresh(true) }
        }
        bus.addSigHandler(TrayWatcher.StatusNotifierHostRegistered::class.java) { scope.launch(Dispatchers.IO) { refresh(false) } }
        bus.addSigHandler(TrayWatcher.StatusNotifierHostUnregistered::class.java) { scope.launch(Dispatchers.IO) { refresh(false) } }
        refresh(true)
    }

    @Synchronized private fun refresh(reset: Boolean) {
        if (closed) return
        if (reset) registered = false
        val ready = runCatching {
            val path = "/StatusNotifierWatcher"
            val props = bus.getRemoteObject(WATCHER, path, Properties::class.java)
            val host = props.Get<Any>(WATCHER, "IsStatusNotifierHostRegistered")
            if (host != true && (host as? Variant<*>)?.value != true) return@runCatching false
            if (!registered) bus.getRemoteObject(WATCHER, path, TrayWatcher::class.java).RegisterStatusNotifierItem(ITEM)
            registered = true
            true
        }.getOrDefault(false)
        available(ready)
    }

    override fun close() {
        closed = true
        bus.close()
    }
}
