/*
 * Copyright 2017-2020 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.spring.runtime;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.CollectionUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Supports representing a Micronaut {@link io.micronaut.data.model.Page} as a Spring Page.
 *
 * @author graemerocher
 * @since 1.0.0
 * @param <T> The paged type
 */
@Internal
class PageDelegate<T> implements Page<T> {

    private final io.micronaut.data.model.Page<T> delegate;

    /**
     * Default constructor.
     * @param delegate The object to delegate to
     */
    PageDelegate(io.micronaut.data.model.Page<T> delegate) {
        this.delegate = delegate;
    }

    @Override
    public int getNumber() {
        return delegate.getPageNumber();
    }

    @Override
    public int getSize() {
        return delegate.getPageable().isUnpaged() ? getNumberOfElements() : delegate.getSize();
    }

    @Override
    public int getTotalPages() {
        if (delegate.getPageable().isUnpaged()) {
            int size = getSize();
            return size == 0 ? 1 : (int) Math.ceil((double) getTotalElements() / size);
        }
        return delegate.getTotalPages();
    }

    @Override
    public int getNumberOfElements() {
        return delegate.getNumberOfElements();
    }

    @Override
    public long getTotalElements() {
        return delegate.getTotalSize();
    }

    @Override
    public <U> Page<U> map(Function<? super T, ? extends U> converter) {
        return new PageDelegate<>(
                io.micronaut.data.model.Page.of(
                        getContent().stream().map(converter).collect(Collectors.toList()),
                        delegate.getPageable(),
                        delegate.getTotalSize()
                )
        );
    }

    @Override
    public Iterator<T> iterator() {
        return delegate.iterator();
    }

    @Override
    public List<T> getContent() {
        return delegate.getContent();
    }

    @Override
    public boolean hasContent() {
        return !delegate.isEmpty();
    }

    @Override
    public Sort getSort() {
        return toSort(delegate.getSort());
    }

    @Override
    public Pageable getPageable() {
        return delegate.getPageable().isUnpaged() ? Pageable.unpaged(getSort()) : Page.super.getPageable();
    }

    @Override
    public boolean isFirst() {
        return !hasPrevious();
    }

    @Override
    public boolean isLast() {
        return !hasNext();
    }

    @Override
    public boolean hasNext() {
        return getNumber() + 1 < getTotalPages();
    }

    @Override
    public boolean hasPrevious() {
        return getNumber() > 0;
    }

    @Override
    public Pageable nextPageable() {
        return toPageable(delegate.nextPageable());
    }

    @Override
    public Pageable previousPageable() {
        return toPageable(delegate.previousPageable());
    }

    /**
     * Converts a Micronaut sort to a Spring sort.
     *
     * @param sort The Micronaut sort
     * @return The Spring sort
     */
    static Sort toSort(io.micronaut.data.model.Sort sort) {
        List<io.micronaut.data.model.Sort.Order> orderBy = sort.getOrderBy();
        if (CollectionUtils.isEmpty(orderBy)) {
            return Sort.unsorted();
        } else {
            return new SortDelegate(sort);
        }
    }

    /**
     * Converts a Micronaut pageable to a Spring pageable, an unpaged pageable to {@link Pageable#unpaged()}.
     *
     * @param pageable The Micronaut pageable
     * @return The Spring pageable
     */
    static Pageable toPageable(io.micronaut.data.model.Pageable pageable) {
        return pageable.isUnpaged() ? Pageable.unpaged() : new PageableDelegate(pageable);
    }

    /**
     * A pageable delegate impl.
     */
    static class PageableDelegate extends PageRequest {

        PageableDelegate(io.micronaut.data.model.Pageable pageable) {
            super(pageable.getNumber(), pageable.getSize(), new SortDelegate(pageable.getSort()));
        }

    }

    /**
     * A sort delegate impl.
     */
    static class SortDelegate extends Sort {

        private final io.micronaut.data.model.Sort delegate;

        SortDelegate(io.micronaut.data.model.Sort delegate) {
            super(Collections.emptyList()); // not used in reality
            this.delegate = delegate;
        }

        @Override
        public boolean isEmpty() {
            return delegate.getOrderBy().isEmpty();
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            // Sort compares the orders returned by the iterator
            return super.equals(obj);
        }

        @Override
        public int hashCode() {
            // Sort hashes its own orders, which are empty here: hash the delegated orders like equals compares them,
            // as List.hashCode() does, without collecting them into a list
            int hashCode = 1;
            for (Order order : this) {
                hashCode = 31 * hashCode + order.hashCode();
            }
            return hashCode;
        }

        @Override
        public Sort and(Sort sort) {
            for (Order order : sort) {
                delegate.order(
                        order.getProperty(),
                        io.micronaut.data.model.Sort.Order.Direction.valueOf(
                                order.getDirection().name()
                        )
                );
            }
            return this;
        }

        @Override
        @Nullable
        public Order getOrderFor(String property) {
            return delegate.getOrderBy().stream().filter(o -> o.getProperty().equals(property))
                        .map(order ->
                                new Order(Direction.valueOf(order.getDirection().name()), order.getProperty()))
                        .findFirst().orElse(null);
        }

        @Override
        public Iterator<Order> iterator() {
            Iterator<io.micronaut.data.model.Sort.Order> i = delegate.getOrderBy().iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return i.hasNext();
                }

                @Override
                public Order next() {
                    io.micronaut.data.model.Sort.Order next = i.next();
                    return new Order(Direction.valueOf(next.getDirection().name()), next.getProperty());
                }
            };
        }
    }
}
