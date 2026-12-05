@file:OptIn(ExperimentalSerializationApi::class)

package app.echo.core.model.music

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonClassDiscriminator

// Shelves (`models/echo/shelf.ts`) and quick search (`models/echo/quick-search.ts`).
//
// Node's `more: Feed<Shelf>` / `feed: Feed<Shelf>` are server-side paging handles the view turns into
// ids. On the phone they are a lazy loader, kept out of the JSON.

/** Loads one page of a "See all" list or a category's feed. [page] starts at 1. */
public fun interface ShelfFeed {
    public suspend fun load(page: Int): ShelfPage
}

public data class ShelfPage(val shelves: List<Shelf>, val hasMore: Boolean)

@Serializable
public enum class ShelfLayout { Linear, Grid }

@Serializable
public data class ShelfCategory(
    val id: String,
    val title: String,
    @Transient val feed: ShelfFeed? = null,
    val subtitle: String? = null,
    val image: ImageHolder? = null,
    val backgroundColor: String? = null,
    val extras: Extras = emptyMap(),
)

@Serializable
@JsonClassDiscriminator("shelfKind")
public sealed interface Shelf {
    @Serializable
    @SerialName("Items")
    public data class Items(
        val id: String,
        val title: String,
        val list: List<EchoMediaItem>,
        val subtitle: String? = null,
        val layout: ShelfLayout = ShelfLayout.Linear,
        @Transient val more: ShelfFeed? = null,
        val extras: Extras = emptyMap(),
    ) : Shelf

    @Serializable
    @SerialName("Tracks")
    public data class Tracks(
        val id: String,
        val title: String,
        val list: List<Track>,
        val subtitle: String? = null,
        val layout: ShelfLayout = ShelfLayout.Linear,
        @Transient val more: ShelfFeed? = null,
        val extras: Extras = emptyMap(),
    ) : Shelf

    @Serializable
    @SerialName("Categories")
    public data class Categories(
        val id: String,
        val title: String,
        val list: List<ShelfCategory>,
        val subtitle: String? = null,
        val layout: ShelfLayout = ShelfLayout.Linear,
        @Transient val more: ShelfFeed? = null,
        val extras: Extras = emptyMap(),
    ) : Shelf

    @Serializable
    @SerialName("Item")
    public data class Item(val media: EchoMediaItem) : Shelf

    /** A category on its own (`{ shelfKind: 'Category', ...ShelfCategory }`). */
    @Serializable
    @SerialName("Category")
    public data class Category(
        val id: String,
        val title: String,
        @Transient val feed: ShelfFeed? = null,
        val subtitle: String? = null,
        val image: ImageHolder? = null,
        val backgroundColor: String? = null,
        val extras: Extras = emptyMap(),
    ) : Shelf
}

@Serializable
@JsonClassDiscriminator("kind")
public sealed interface QuickSearchItem {
    public val searched: Boolean

    @Serializable
    @SerialName("Query")
    public data class Query(val query: String, override val searched: Boolean, val extras: Extras = emptyMap()) :
        QuickSearchItem

    @Serializable
    @SerialName("Media")
    public data class Media(val media: EchoMediaItem, override val searched: Boolean) : QuickSearchItem
}
