package com.felipe.localdrop.network

object Protocol {
    const val TCP_PORT = 47381
    const val UDP_DISCOVERY_PORT = 47382
    const val DLNA_HTTP_PORT = 47383
    const val STREAM_HTTP_PORT = 47384

    const val SSDP_MULTICAST_ADDR = "239.255.255.250"
    const val SSDP_PORT = 1900

    const val NSD_SERVICE_TYPE = "_localdrop._tcp."
    const val NSD_SERVICE_PREFIX = "LocalDrop-"
    const val BUFFER_SIZE = 65536
    const val MAX_HEADER_BYTES = 65536

    const val UDP_MSG_DISCOVER = "DISCOVER"
    const val UDP_MSG_ANNOUNCE = "ANNOUNCE"

    const val CMD_FILE = "FILE"
    const val CMD_PLAY_MEDIA = "PLAY_MEDIA"
    const val CMD_MIRROR_START = "MIRROR_START"
}
