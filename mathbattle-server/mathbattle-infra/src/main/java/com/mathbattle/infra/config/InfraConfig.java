package com.mathbattle.infra.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.util.List;

@Configuration
@EnableConfigurationProperties(MathBattleProperties.class)
public class InfraConfig {

    @Bean
    public S3Client s3Client(MathBattleProperties props) {
        var r = props.rustfs();
        return S3Client.builder()
                .endpointOverride(URI.create(r.endpoint()))
                .region(Region.of(r.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(r.accessKey(), r.secretKey())))
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(r.pathStyle())
                        .build())
                .build();
    }

    @Bean
    public S3Presigner s3Presigner(MathBattleProperties props) {
        var r = props.rustfs();
        String presignEndpoint = (r.publicEndpoint() != null && !r.publicEndpoint().isBlank())
                ? r.publicEndpoint()
                : r.endpoint();
        return S3Presigner.builder()
                .endpointOverride(URI.create(presignEndpoint))
                .region(Region.of(r.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(r.accessKey(), r.secretKey())))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(r.pathStyle())
                        .build())
                .build();
    }

    @Bean
    public RestClient weChatRestClient() {
        return RestClient.builder().build();
    }

    @Bean
    @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> runtimeMetaAdvanceScript() {
        return loadListScript("lua/runtime_meta_advance.lua");
    }

    @Bean
    public DefaultRedisScript<Long> lbUpsertIfNewerScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/lb_upsert_if_newer.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> wsAuthBindScript() { return loadListScript("lua/ws_auth_bind.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> wsUnbindIfMatchScript() { return loadListScript("lua/ws_unbind_if_match.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> matchJoinScript() { return loadListScript("lua/match_join.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> matchCancelScript() { return loadListScript("lua/match_cancel.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> matchLeaseRenewScript() { return loadListScript("lua/match_lease_renew.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> matchCommitScript() { return loadListScript("lua/match_commit.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> matchReapCheckScript() { return loadListScript("lua/match_reap_check.lua"); }

    @Bean
    public DefaultRedisScript<Long> matchQueuePruneScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/match_queue_prune.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> roomMarkAdmittedScript() { return loadListScript("lua/room_mark_admitted.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> roomCasCommitScript() { return loadListScript("lua/room_cas_commit.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> roomHeartbeatScript() { return loadListScript("lua/room_heartbeat.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> lobbyHeartbeatScript() { return loadListScript("lua/lobby_heartbeat.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> roomFinalizeCleanupScript() { return loadListScript("lua/room_finalize_cleanup.lua"); }

    @Bean @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> ticketLookupScript() { return loadListScript("lua/ticket_lookup.lua"); }

    @SuppressWarnings("rawtypes")
    private DefaultRedisScript<List> loadListScript(String path) {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(List.class);
        return script;
    }
}
