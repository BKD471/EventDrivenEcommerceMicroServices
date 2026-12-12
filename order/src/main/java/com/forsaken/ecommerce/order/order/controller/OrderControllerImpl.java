package com.forsaken.ecommerce.order.order.controller;

import com.forsaken.ecommerce.common.exceptions.BusinessException;
import com.forsaken.ecommerce.common.exceptions.CustomerNotFoundExceptions;
import com.forsaken.ecommerce.common.exceptions.PaymentFailedExceptions;
import com.forsaken.ecommerce.common.exceptions.ProductNotFoundExceptions;
import com.forsaken.ecommerce.common.responses.ApiResponse;
import com.forsaken.ecommerce.common.responses.PagedResponse;
import com.forsaken.ecommerce.order.order.dto.OrderRequest;
import com.forsaken.ecommerce.order.order.dto.OrderResponse;
import com.forsaken.ecommerce.order.order.model.OrderSagaStatus;
import com.forsaken.ecommerce.order.order.service.IOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutionException;

@RestController
@RequiredArgsConstructor
public class OrderControllerImpl implements IOrderController {

    private final IOrderService orderService;

    @Override
    @PreAuthorize("hasAuthority('SCOPE_ecommerce:admin') or (hasAuthority('SCOPE_orders:write') and @apiAccess.owns(authentication, #p0.customerId()))")
    public ResponseEntity<ApiResponse<Integer>> createOrder(final OrderRequest request)
            throws ExecutionException, InterruptedException, CustomerNotFoundExceptions,
            BusinessException, PaymentFailedExceptions, ProductNotFoundExceptions {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(
                        ApiResponse.<Integer>builder()
                                .status(ApiResponse.Status.SUCCESS)
                                .data(orderService.createOrder(request))
                                .message("Order Created Successfully.")
                                .build()
                );
    }

    @Override
    @PreAuthorize("hasAuthority('SCOPE_ecommerce:admin')")
    public ResponseEntity<ApiResponse<PagedResponse<OrderResponse>>> findAll(
            final Integer page,
            final Integer size
    ) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(
                        ApiResponse.<PagedResponse<OrderResponse>>builder()
                                .status(ApiResponse.Status.SUCCESS)
                                .data(orderService.findAllOrders(page, size))
                                .message("Find All Orders.")
                                .build()
                );
    }

    @Override
    @PreAuthorize("hasAuthority('SCOPE_ecommerce:admin') or (hasAuthority('SCOPE_orders:read') and @apiAccess.owns(authentication, #p0))")
    public ResponseEntity<ApiResponse<PagedResponse<OrderResponse>>> findAllOrdersByCustomerId(
            final String customerId,
            final LocalDateTime fromDate,
            final LocalDateTime toDate,
            final Integer page,
            final Integer size
    ) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(
                        ApiResponse.<PagedResponse<OrderResponse>>builder()
                                .status(ApiResponse.Status.SUCCESS)
                                .data(orderService.findAllOrdersByCustomerId(customerId, fromDate, toDate, page, size))
                                .message("Find All Orders By Customer Id.")
                                .build()
                );
    }

    @Override
    @PreAuthorize("hasAuthority('SCOPE_ecommerce:admin') or (hasAuthority('SCOPE_orders:read') and @orderOwnership.ownsId(authentication, #p0))")
    public ResponseEntity<ApiResponse<OrderResponse>> findById(final Integer orderId) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(
                        ApiResponse.<OrderResponse>builder()
                                .status(ApiResponse.Status.SUCCESS)
                                .data(orderService.findById(orderId))
                                .message("Find By Order Id.")
                                .build()
                );
    }

    @Override
    @PreAuthorize("hasAuthority('SCOPE_ecommerce:admin') or hasRole('ORDER_SERVICE')")
    public ResponseEntity<ApiResponse<OrderSagaStatus>> findSagaStatusByReference(final String reference) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(
                        ApiResponse.<OrderSagaStatus>builder()
                                .status(ApiResponse.Status.SUCCESS)
                                .data(orderService.findSagaStatusByReference(reference))
                                .message("Find Order Saga Status By Reference.")
                                .build()
                );
    }
}
