#import <Foundation/Foundation.h>
#import <Network/Network.h>
#import <Security/Security.h>
#include "reader_network.h"

@interface ReaderNetworkState : NSObject
@property NSCondition *condition;
@property NSMutableData *data;
@property NSString *error;
@property BOOL finished;
@property nw_connection_t connection;
- (void)finish:(NSString *)error;
- (void)receive;
@end
@implementation ReaderNetworkState
- (instancetype)init { if ((self = [super init])) { _condition = [NSCondition new]; _data = [NSMutableData new]; } return self; }
- (void)finish:(NSString *)error {
    [_condition lock];
    if (!_finished) { _finished = YES; _error = error; [_condition broadcast]; }
    [_condition unlock];
}
- (void)receive {
    nw_connection_receive(_connection, 1, 65536, ^(dispatch_data_t content, nw_content_context_t context, bool complete, nw_error_t error) {
        [self.condition lock];
        if (!self.finished && content) {
            dispatch_data_apply(content, ^bool(dispatch_data_t region, size_t offset, const void *buffer, size_t size) {
                [self.data appendBytes:buffer length:size]; return true;
            });
            if (self.data.length > 32 * 1024 * 1024) { self.finished = YES; self.error = @"网页响应超过 32 MB"; }
        }
        if (error && !self.finished) { self.finished = YES; self.error = [NSString stringWithFormat:@"网络读取失败：%d", nw_error_get_error_code(error)]; }
        if (complete) self.finished = YES;
        BOOL finished = self.finished;
        if (finished) [self.condition broadcast];
        [self.condition unlock];
        if (!finished) [self receive];
    });
}
@end

int reader_network_request(const char *ip, const char *host, int port, int tls,
    const unsigned char *request, size_t request_length, int timeout_ms,
    ReaderNetworkCancelled cancelled, void *opaque, unsigned char **output, size_t *length, char **error) {
    @autoreleasepool {
        *output = NULL; *length = 0; *error = NULL;
        ReaderNetworkState *state = [ReaderNetworkState new];
        nw_parameters_configure_protocol_block_t secure = tls ? ^(nw_protocol_options_t options) {
            sec_protocol_options_t security = nw_tls_copy_sec_protocol_options(options);
            sec_protocol_options_set_tls_server_name(security, host);
            // System trust and hostname verification remain enabled; no custom trust callback.
            sec_protocol_options_add_tls_application_protocol(security, "http/1.1");
        } : NW_PARAMETERS_DISABLE_PROTOCOL;
        nw_parameters_t parameters = nw_parameters_create_secure_tcp(secure, NW_PARAMETERS_DEFAULT_CONFIGURATION);
        char service[8]; snprintf(service, sizeof(service), "%d", port);
        state.connection = nw_connection_create(nw_endpoint_create_host(ip, service), parameters);
        dispatch_queue_t queue = dispatch_queue_create("com.compose.read.source-network", DISPATCH_QUEUE_SERIAL);
        nw_connection_set_queue(state.connection, queue);
        NSData *payload = [NSData dataWithBytes:request length:request_length];
        nw_connection_set_state_changed_handler(state.connection, ^(nw_connection_state_t status, nw_error_t failure) {
            if (status == nw_connection_state_ready) {
                dispatch_data_t bytes = dispatch_data_create(payload.bytes, payload.length, queue, ^{ (void)payload; });
                nw_connection_send(state.connection, bytes, NW_CONNECTION_DEFAULT_MESSAGE_CONTEXT, false, ^(nw_error_t sendError) {
                    if (sendError) [state finish:[NSString stringWithFormat:@"网络发送失败：%d", nw_error_get_error_code(sendError)]];
                    else [state receive];
                });
            } else if (status == nw_connection_state_failed || status == nw_connection_state_waiting) {
                [state finish:[NSString stringWithFormat:@"网络连接失败：%d", failure ? nw_error_get_error_code(failure) : -1]];
            } else if (status == nw_connection_state_cancelled) { [state finish:@"网络请求已取消"]; }
        });
        nw_connection_start(state.connection);
        NSTimeInterval deadline = NSProcessInfo.processInfo.systemUptime + timeout_ms / 1000.0;
        [state.condition lock];
        while (!state.finished) {
            if (cancelled(opaque) || NSProcessInfo.processInfo.systemUptime >= deadline) {
                state.finished = YES; state.error = @"网络请求超时或已取消"; break;
            }
            [state.condition waitUntilDate:[NSDate dateWithTimeIntervalSinceNow:0.05]];
        }
        if (state.error) *error = strdup(state.error.UTF8String);
        else {
            *length = state.data.length;
            *output = malloc(MAX((size_t)1, *length));
            if (*output) memcpy(*output, state.data.bytes, *length);
            else *error = strdup("网络响应内存不足");
        }
        [state.condition unlock];
        nw_connection_set_state_changed_handler(state.connection, NULL);
        nw_connection_cancel(state.connection);
        return *error != NULL;
    }
}
void reader_network_free(void *value) { free(value); }
