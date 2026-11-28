package com.wikantik.pressroom.business.fetch;

/** A fetched file of any type: the name to store it under, its content type (null when unknown) and its bytes. */
public record FetchedDocument(String fileName, String contentType, byte[] bytes) {
    public long size() {
        return bytes.length;
    }
}
