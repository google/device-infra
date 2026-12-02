/*
 * Copyright 2022 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.devtools.mobileharness.infra.monitoring;

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.monitoring.proto.MonitoredRecordProto.Attribute;
import com.google.devtools.mobileharness.infra.monitoring.proto.MonitoredRecordProto.MonitoredEntry;
import com.google.devtools.mobileharness.infra.monitoring.proto.MonitoredRecordProto.MonitoredRecord;
import com.google.protobuf.ByteString;
import com.google.protobuf.util.Timestamps;
import com.google.pubsub.v1.PublishRequest;
import com.google.pubsub.v1.PublishResponse;
import com.google.pubsub.v1.PublisherGrpc;
import com.google.pubsub.v1.PubsubMessage;
import io.grpc.ManagedChannel;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import io.grpc.testing.GrpcCleanupRule;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class PubsubClientImplTest {

  private static final String TOPIC = "projects/test-project/topics/test-topic";

  @Rule public final GrpcCleanupRule grpcCleanup = new GrpcCleanupRule();

  private final List<PublishRequest> publishedRequests = new ArrayList<>();
  private PubsubClientImpl pubsubClient;

  @Before
  public void setUp() throws Exception {
    String serverName = InProcessServerBuilder.generateName();
    grpcCleanup.register(
        InProcessServerBuilder.forName(serverName)
            .directExecutor()
            .addService(
                new PublisherGrpc.PublisherImplBase() {
                  @Override
                  public void publish(
                      PublishRequest request, StreamObserver<PublishResponse> responseObserver) {
                    publishedRequests.add(request);
                    responseObserver.onNext(PublishResponse.getDefaultInstance());
                    responseObserver.onCompleted();
                  }
                })
            .build()
            .start());
    ManagedChannel channel =
        grpcCleanup.register(InProcessChannelBuilder.forName(serverName).directExecutor().build());
    pubsubClient = new PubsubClientImpl(TOPIC, () -> PublisherGrpc.newFutureStub(channel));
  }

  @Test
  public void push_setsBatchSizeAttributeOnEachMessage() {
    MonitoredRecord record1 =
        MonitoredRecord.newBuilder().setTimestamp(Timestamps.fromSeconds(1000)).build();
    MonitoredRecord record2 =
        MonitoredRecord.newBuilder().setTimestamp(Timestamps.fromSeconds(1000)).build();

    pubsubClient.push(ImmutableList.of(record1, record2), id -> {}, err -> {});

    assertThat(publishedRequests).hasSize(1);
    PublishRequest request = publishedRequests.get(0);
    assertThat(request.getTopic()).isEqualTo(TOPIC);
    assertThat(request.getMessagesList()).hasSize(2);
    for (PubsubMessage message : request.getMessagesList()) {
      assertThat(message.getAttributesMap())
          .containsEntry(PubsubClientImpl.BATCH_SIZE_ATTRIBUTE, "2");
    }
  }

  @Test
  public void push_excludesNullMessagesFromBatchSize() {
    List<MonitoredRecord> records = new ArrayList<>();
    records.add(MonitoredRecord.newBuilder().setTimestamp(Timestamps.fromSeconds(1000)).build());
    records.add(null);
    records.add(MonitoredRecord.newBuilder().setTimestamp(Timestamps.fromSeconds(1000)).build());

    pubsubClient.push(records, id -> {}, err -> {});

    assertThat(publishedRequests).hasSize(1);
    PublishRequest request = publishedRequests.get(0);
    assertThat(request.getMessagesList()).hasSize(2);
    for (PubsubMessage message : request.getMessagesList()) {
      assertThat(message.getAttributesMap())
          .containsEntry(PubsubClientImpl.BATCH_SIZE_ATTRIBUTE, "2");
    }
  }

  @Test
  public void push_multiplePublishRequests_setsTotalBatchSizeAcrossAllRequests() {
    List<MonitoredRecord> records = Collections.nCopies(1001, MonitoredRecord.getDefaultInstance());

    pubsubClient.push(records, id -> {}, err -> {});

    assertThat(publishedRequests).hasSize(2);
    assertThat(publishedRequests.get(0).getMessagesList()).hasSize(1000);
    assertThat(publishedRequests.get(1).getMessagesList()).hasSize(1);
    for (PublishRequest request : publishedRequests) {
      for (PubsubMessage message : request.getMessagesList()) {
        assertThat(message.getAttributesMap())
            .containsEntry(PubsubClientImpl.BATCH_SIZE_ATTRIBUTE, "1001");
      }
    }
  }

  @Test
  public void push_onlyNullMessages_doesNotPublish() {
    pubsubClient.push(Collections.singletonList((MonitoredRecord) null), id -> {}, err -> {});

    assertThat(publishedRequests).isEmpty();
  }

  @Test
  public void serialize_success() {
    MonitoredRecord monitoredRecord =
        MonitoredRecord.newBuilder()
            .setTimestamp(Timestamps.fromSeconds(1234567890))
            .setHostEntry(
                MonitoredEntry.newBuilder()
                    .putIdentifier("host_key", "host_value")
                    .addAttribute(
                        Attribute.newBuilder().setName("host_name").setValue("host_value")))
            .addDeviceEntry(
                MonitoredEntry.newBuilder()
                    .putIdentifier("device_key", "device_value")
                    .addAttribute(
                        Attribute.newBuilder().setName("device_name").setValue("device_value")))
            .build();
    Optional<ByteString> serializedData = PubsubClientImpl.serialize(monitoredRecord);
    assertThat(serializedData).isPresent();
    assertThat(serializedData.get().toStringUtf8())
        .isEqualTo(
            """
            {
              "timestamp": "2009-02-13T23:31:30Z",
              "host_entry": {
                "identifier": {
                  "host_key": "host_value"
                },
                "attribute": [{
                  "name": "host_name",
                  "value": "host_value"
                }]
              },
              "device_entry": [{
                "identifier": {
                  "device_key": "device_value"
                },
                "attribute": [{
                  "name": "device_name",
                  "value": "device_value"
                }]
              }]
            }\
            """);
  }
}
