package com.felipe.localdrop.network

object Protocol {
    const val TCP_PORT = 47381
    const val UDP_DISCOVERY_PORT = 47382
    const val NSD_SERVICE_TYPE = "_localdrop._tcp."
    const val NSD_SERVICE_PREFIX = "LocalDrop-"
    const val BUFFER_SIZE = 65536
    const val MAX_HEADER_BYTES = 65536

    const val UDP_MSG_DISCOVER = "DISCOVER"
    const val UDP_MSG_ANNOUNCE = "ANNOUNCE"
}
